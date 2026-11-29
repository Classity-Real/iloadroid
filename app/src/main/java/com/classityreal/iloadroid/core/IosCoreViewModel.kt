package com.classityreal.iloadroid.core

import androidx.lifecycle.ViewModel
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
class IosCoreViewModel : ViewModel() {

    private val session: AppleLoginSession by lazy {
        initNative()
        AppleLoginSession()
    }

    private val _authState = MutableStateFlow<AuthUiState>(AuthUiState.SignedOut)
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val _deviceState = MutableStateFlow<DeviceUiState>(DeviceUiState.NoDevice)
    val deviceState: StateFlow<DeviceUiState> = _deviceState.asStateFlow()

    private val _installState = MutableStateFlow<InstallUiState>(InstallUiState.Idle)
    val installState: StateFlow<InstallUiState> = _installState.asStateFlow()

    private var pendingEmail: String? = null

    init {
        // Auto-detect: poll in the background for the whole lifetime of
        // this screen instead of asking the person to hit "scan" or type
        // anything.
        viewModelScope.launch {
            initNative()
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
}
