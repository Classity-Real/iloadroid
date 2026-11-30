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
import uniffi.ios_core.detectSingleDevice
import uniffi.ios_core.initNative

/** Where the Apple-ID sign-in flow currently stands. */
sealed interface AuthUiState {
    data object SignedOut : AuthUiState
    data object SigningIn : AuthUiState
    /** Apple is asking for the code it sent (or is sending) to a trusted device. */
    data class NeedsCode(val smsCandidates: List<String> = emptyList()) : AuthUiState
    data class SignedIn(val email: String) : AuthUiState
    data class Failed(val message: String) : AuthUiState
}

/**
 * Whether a device is currently reachable. There is nothing for the user
 * to type here -- see [IosCoreViewModel]'s device watcher.
 */
sealed interface DeviceUiState {
    data object NoDevice : DeviceUiState
    data class Detected(val udid: String) : DeviceUiState
    /** More than one device at once, which can't be auto-resolved. */
    data class Error(val message: String) : DeviceUiState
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

/** Current Anisette configuration + status shown on the Installation card. */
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
 * Bridges the Compose UI to rust/ios-core's [AppleLoginSession]. The native
 * calls in there are blocking (plain UniFFI sync exports), so every call
 * into them here runs on [Dispatchers.IO].
 *
 * Device detection is automatic (see [deviceState]): there is no UDID or
 * usbmuxd address for the person to type. It polls
 * `uniffi.ios_core.detectSingleDevice()`, which always looks at a fixed
 * on-device socket (see `DEFAULT_USBMUXD_SOCKET` in
 * rust/ios-core/src/lib.rs) that a root-launched usbmuxd-compatible daemon
 * is expected to bind to. That daemon doesn't exist yet -- see the module
 * docs there -- so until it's built, [deviceState] will correctly but
 * unhelpfully stay [DeviceUiState.NoDevice] even with a device plugged in
 * and root granted. That daemon is the next milestone, not a bug here.
 */
class IosCoreViewModel(application: Application) : AndroidViewModel(application) {

    // isideload persists anisette state and signing certs to disk; Android's
    // process cwd (what `FsStorage::default()`'s "." would resolve to) isn't
    // writable, so the real app-private data dir is passed down explicitly.
    private val storageDir: String
        get() = getApplication<Application>().filesDir.absolutePath

    private val session: AppleLoginSession by lazy {
        initNative(storageDir)
        AppleLoginSession()
    }

    private val _authState = MutableStateFlow<AuthUiState>(AuthUiState.SignedOut)
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val _deviceState = MutableStateFlow<DeviceUiState>(DeviceUiState.NoDevice)
    val deviceState: StateFlow<DeviceUiState> = _deviceState.asStateFlow()

    private val _installState = MutableStateFlow<InstallUiState>(InstallUiState.Idle)
    val installState: StateFlow<InstallUiState> = _installState.asStateFlow()

    private val _anisetteState = MutableStateFlow(AnisetteUiState())
    val anisetteState: StateFlow<AnisetteUiState> = _anisetteState.asStateFlow()

    private var pendingEmail: String? = null

    init {
        // Auto-detect: poll in the background for the whole lifetime of
        // this screen instead of asking the person to hit "scan" or type
        // anything.
        viewModelScope.launch {
            initNative(storageDir)
            while (isActive) {
                val result = withContext(Dispatchers.IO) { runCatching { detectSingleDevice() } }
                _deviceState.value = result.fold(
                    onSuccess = { info ->
                        if (info != null) DeviceUiState.Detected(info.udid) else DeviceUiState.NoDevice
                    },
                    onFailure = { DeviceUiState.Error(it.message ?: "Device detection failed") },
                )
                delay(2000)
            }
        }

        // Refresh Anisette status once at start. Native side currently
        // only exposes the URL we last set; full provisioned-state
        // inspection will come once the Rust binding is expanded.
        refreshAnisetteStatus()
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

    /** Installs to whichever device [deviceState] currently reports. */
    fun install(ipaPath: String) {
        val udid = (_deviceState.value as? DeviceUiState.Detected)?.udid
        if (udid == null) {
            _installState.value = InstallUiState.Failed("No device detected")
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

    // ------------------------------------------------------------------
    // Anisette management
    // ------------------------------------------------------------------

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
            // TODO: call native set_anisette_url once the UniFFI export lands.
            // For now we keep the value in the ViewModel so the UI shows
            // the selected server immediately.
            withContext(Dispatchers.IO) {
                // Placeholder until Rust side is wired.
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
                    // Simple reachability check for now. Full client_info
                    // probe will use the native binding later.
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
        // Currently just reflects the in-memory selection. Once native
        // get_anisette_status lands this will pull real provisioned state.
        _anisetteState.update {
            it.copy(
                statusLabel = if (it.isProvisioned) "Provisioned — ready" else "Not provisioned yet",
            )
        }
    }
}
