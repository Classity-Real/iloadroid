package com.classityreal.iloadroid.core

import android.content.Context
import android.util.Log

/**
 * One-shot process init for the native core that requires a real Android
 * [Context] (and therefore cannot go through UniFFI).
 *
 * Must run before any TLS / network call into rust/ios-core. Today that means
 * [IloadroidApp.onCreate], before any [IosCoreViewModel] is constructed.
 */
object NativeInit {
    private const val TAG = "NativeInit"

    @Volatile
    private var initialized = false

    init {
        // Same library UniFFI loads as "ios_core". Safe to load more than
        // once; the second call is a no-op for the JVM.
        System.loadLibrary("ios_core")
    }

    /**
     * Hands a [Context] (use [Context.getApplicationContext]) to
     * `rustls_platform_verifier` so it can read the system trust store via
     * JNI. Idempotent. Throws on failure so the process does not continue
     * with a half-initialized verifier.
     */
    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        try {
            initAndroidTls(context.applicationContext)
            initialized = true
            Log.i(TAG, "rustls-platform-verifier Android init OK")
        } catch (t: Throwable) {
            Log.e(TAG, "rustls-platform-verifier Android init FAILED", t)
            throw t
        }
    }

    /**
     * JNI: Java_com_classityreal_iloadroid_core_NativeInit_initAndroidTls
     * implemented in rust/ios-core/src/lib.rs (cfg target_os = android only).
     */
    private external fun initAndroidTls(context: Context)
}
