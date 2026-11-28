package com.classityreal.iloadroid.core

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.ios_core.AppleLoginSession
import uniffi.ios_core.InstallProgressCallback
import uniffi.ios_core.LoginStep
import uniffi.ios_core.initNative
import uniffi.ios_core.listPairedDevices

/** Where the Apple-ID sign-in flow currently stands. */
sealed interface AuthUiState {
    data object SignedOut : AuthUiState
    data object SigningIn : AuthUiState
    /** Apple is asking for the code it sent (or is sending) to a trusted device. */
    data class NeedsCode(val smsCandidates: List<String> = emptyList()) : AuthUiState
    data class SignedIn(val email: String) : AuthUiState
    data class Failed(val message: String) : AuthUiState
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
 * Install still needs a usbmuxd-compatible daemon reachable at
 * [usbmuxdSocket] -- see rust/ios-core/src/lib.rs. There is no such daemon
 * on stock Android yet, so `installIpa` will fail with a connection error
 * until one exists; that's expected, not a bug in this wiring.
 */
class IosCoreViewModel : ViewModel() {

    private val session: AppleLoginSession by lazy {
        initNative()
        AppleLoginSession()
    }

    private val _authState = MutableStateFlow<AuthUiState>(AuthUiState.SignedOut)
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val _installState = MutableStateFlow<InstallUiState>(InstallUiState.Idle)
    val installState: StateFlow<InstallUiState> = _installState.asStateFlow()

    private var pendingEmail: String? = null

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

    /**
     * @param usbmuxdSocket Unix socket path or `host:port` of a reachable
     *   usbmuxd. There's no such daemon bundled yet, so expect this to fail
     *   with a connection error until one is set up and running.
     */
    fun install(deviceUdid: String, ipaPath: String, usbmuxdSocket: String) {
        _installState.value = InstallUiState.InProgress(0f)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    session.installIpa(
                        deviceUdid,
                        ipaPath,
                        usbmuxdSocket,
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

    /** Lists devices visible on the given usbmuxd socket (see [install]). */
    suspend fun listDevices(usbmuxdSocket: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching { listPairedDevices(usbmuxdSocket).map { it.udid } }
        }
}
