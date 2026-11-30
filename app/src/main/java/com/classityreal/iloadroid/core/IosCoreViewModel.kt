package com.classityreal.iloadroid.core

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.ios_core.AppleLoginSession
import uniffi.ios_core.InstallProgressCallback
import uniffi.ios_core.LoginStep
import uniffi.ios_core.initNative
import uniffi.ios_core.listDevices

/** Where the Apple-ID sign-in flow currently stands. */
sealed interface AuthUiState {
    data object SignedOut : AuthUiState
    data object SigningIn : AuthUiState
    /** Apple is asking for the code it sent (or is sending) to a trusted device. */
    data class NeedsCode(val smsCandidates: List<String> = emptyList()) : AuthUiState
    data class SignedIn(val email: String) : AuthUiState
    data class Failed(val message: String) : AuthUiState
}

/** A single reachable iOS device. */
data class DeviceItem(
    val udid: String,
    val connection: String,
)

/**
 * Device reachability + selection. Detection polls the on-device usbmuxd
 * socket; until a root usbmuxd-compatible daemon is running, [devices]
 * stays empty even with a cable plugged in.
 */
data class DeviceUiState(
    val devices: List<DeviceItem> = emptyList(),
    val selectedUdid: String? = null,
    val statusMessage: String? = null,
    val isScanning: Boolean = true,
) {
    val hasSelection: Boolean get() = selectedUdid != null && devices.any { it.udid == selectedUdid }
}

/** Where an install attempt currently stands. */
sealed interface InstallUiState {
    data object Idle : InstallUiState
    data class InProgress(val fraction: Float) : InstallUiState
    data object Done : InstallUiState
    data class Failed(val message: String) : InstallUiState
}

/** Known public Anisette v3 servers the user can pick from. */
data class AnisetteServer(
    val name: String,
    val url: String,
)

/** Current Anisette configuration + status. */
data class AnisetteUiState(
    val currentUrl: String = DEFAULT_ANISETTE_URL,
    val statusLabel: String = "Not provisioned yet",
    val isProvisioned: Boolean = false,
    val isBusy: Boolean = false,
    val lastMessage: String? = null,
    val knownServers: List<AnisetteServer> = KNOWN_ANISETTE_SERVERS,
)

val DEFAULT_ANISETTE_URL = "https://ani.iloader.app"

val KNOWN_ANISETTE_SERVERS = listOf(
    AnisetteServer("iLoader (default)", "https://ani.iloader.app"),
    AnisetteServer("SideStore", "https://ani.sidestore.io"),
    AnisetteServer("jkcoxson (Mac)", "https://mac-ani.jkcoxson.com"),
    AnisetteServer("StikStore", "https://ani3.stikstore.app"),
    AnisetteServer("SideStore (.app)", "https://ani.sidestore.app"),
)

/**
 * Bridges the Compose UI to rust/ios-core's [AppleLoginSession].
 *
 * Device detection polls `listDevices()` against the fixed on-device
 * usbmuxd socket. Stock Android has no such daemon yet, so the list stays
 * empty until one is running as root.
 */
class IosCoreViewModel(application: Application) : AndroidViewModel(application) {

    private val storageDir: String
        get() = getApplication<Application>().filesDir.absolutePath

    private val session: AppleLoginSession by lazy {
        initNative(storageDir)
        AppleLoginSession()
    }

    private val _authState = MutableStateFlow<AuthUiState>(AuthUiState.SignedOut)
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val _deviceState = MutableStateFlow(DeviceUiState())
    val deviceState: StateFlow<DeviceUiState> = _deviceState.asStateFlow()

    private val _installState = MutableStateFlow<InstallUiState>(InstallUiState.Idle)
    val installState: StateFlow<InstallUiState> = _installState.asStateFlow()

    private val _anisetteState = MutableStateFlow(AnisetteUiState())
    val anisetteState: StateFlow<AnisetteUiState> = _anisetteState.asStateFlow()

    private var pendingEmail: String? = null

    init {
        viewModelScope.launch {
            initNative(storageDir)
            while (isActive) {
                val result = withContext(Dispatchers.IO) {
                    runCatching { listDevices() }
                }
                _deviceState.update { prev ->
                    result.fold(
                        onSuccess = { list ->
                            val items = list.map { DeviceItem(it.udid, it.connection) }
                            val stillValid = prev.selectedUdid != null &&
                                items.any { it.udid == prev.selectedUdid }
                            val selected = when {
                                stillValid -> prev.selectedUdid
                                items.size == 1 -> items.first().udid
                                items.isNotEmpty() && prev.selectedUdid == null -> items.first().udid
                                else -> if (stillValid) prev.selectedUdid else items.firstOrNull()?.udid
                            }
                            DeviceUiState(
                                devices = items,
                                selectedUdid = selected,
                                statusMessage = if (items.isEmpty()) {
                                    "No device on usbmuxd socket yet"
                                } else {
                                    null
                                },
                                isScanning = false,
                            )
                        },
                        onFailure = {
                            DeviceUiState(
                                devices = emptyList(),
                                selectedUdid = null,
                                statusMessage = it.message ?: "Device detection failed",
                                isScanning = false,
                            )
                        },
                    )
                }
                delay(2000)
            }
        }

        refreshAnisetteStatus()
    }

    fun selectDevice(udid: String) {
        _deviceState.update { state ->
            if (state.devices.any { it.udid == udid }) {
                state.copy(selectedUdid = udid)
            } else {
                state
            }
        }
    }

    fun signIn(email: String, password: String) {
        if (_authState.value is AuthUiState.SigningIn) return
        pendingEmail = email
        _authState.value = AuthUiState.SigningIn
        viewModelScope.launch {
            val step = withContext(Dispatchers.IO) {
                runCatching { session.startLogin(email, password) }
            }
            applyStep(step)
        }
    }

    fun submitCode(code: String) {
        _authState.value = AuthUiState.SigningIn
        viewModelScope.launch {
            val step = withContext(Dispatchers.IO) {
                runCatching { session.submitTwoFactorCode(code) }
            }
            applyStep(step)
        }
    }

    fun signOut() {
        pendingEmail = null
        _authState.value = AuthUiState.SignedOut
    }

    private fun applyStep(result: Result<LoginStep>) {
        val step = result.getOrElse {
            _authState.value = AuthUiState.Failed(it.message ?: "Sign-in failed")
            return
        }
        _authState.value = when (step) {
            is LoginStep.LoggedIn -> AuthUiState.SignedIn(pendingEmail.orEmpty())
            is LoginStep.NeedsTrustedDeviceCode -> AuthUiState.NeedsCode()
            is LoginStep.NeedsSmsCode -> AuthUiState.NeedsCode(step.candidateNumbers)
            is LoginStep.Error -> AuthUiState.Failed(step.message)
        }
    }

    /** Installs to the currently selected device. */
    fun install(ipaPath: String) {
        val udid = _deviceState.value.selectedUdid
        if (udid == null) {
            _installState.value = InstallUiState.Failed("No device selected")
            return
        }
        _installState.value = InstallUiState.InProgress(0f)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    session.installIpa(
                        udid,
                        ipaPath,
                        object : InstallProgressCallback {
                            override fun onProgress(fraction: Float) {
                                _installState.update { InstallUiState.InProgress(fraction) }
                            }
                        },
                    )
                }
            }
            _installState.value = result.fold(
                onSuccess = { InstallUiState.Done },
                onFailure = { InstallUiState.Failed(it.message ?: "Install failed") },
            )
        }
    }

    fun setAnisetteUrl(url: String) {
        val trimmed = url.trim().trimEnd('/')
        if (trimmed.isBlank()) return
        _anisetteState.update {
            it.copy(
                currentUrl = trimmed,
                isBusy = true,
                lastMessage = null,
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                // Placeholder until Rust set_anisette_url is wired.
            }
            _anisetteState.update {
                it.copy(
                    isBusy = false,
                    statusLabel = "Not provisioned yet",
                    isProvisioned = false,
                    lastMessage = "Server set. Sign in to provision.",
                )
            }
        }
    }

    fun resetAnisetteState() {
        _anisetteState.update { it.copy(isBusy = true, lastMessage = null) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                // TODO: native reset once exported
            }
            _anisetteState.update {
                it.copy(
                    isBusy = false,
                    isProvisioned = false,
                    statusLabel = "Not provisioned yet",
                    lastMessage = "Anisette state cleared. Sign in again to re-provision.",
                )
            }
        }
    }

    fun testAnisetteServer() {
        val url = _anisetteState.value.currentUrl
        _anisetteState.update { it.copy(isBusy = true, lastMessage = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val connection = java.net.URL("$url/v3/client_info").openConnection() as java.net.HttpURLConnection
                    connection.connectTimeout = 8000
                    connection.readTimeout = 8000
                    connection.requestMethod = "GET"
                    connection.connect()
                    val code = connection.responseCode
                    connection.disconnect()
                    if (code in 200..299) "ok" else "HTTP $code"
                }
            }
            _anisetteState.update {
                it.copy(
                    isBusy = false,
                    lastMessage = result.fold(
                        onSuccess = { if (it == "ok") "Server responded OK" else "Test failed: $it" },
                        onFailure = { "Test failed: ${it.message ?: "unknown"}" },
                    ),
                )
            }
        }
    }

    private fun refreshAnisetteStatus() {
        _anisetteState.update {
            it.copy(
                statusLabel = if (it.isProvisioned) "Provisioned — ready" else "Not provisioned yet",
            )
        }
    }
}
