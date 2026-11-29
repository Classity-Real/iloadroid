package com.classityreal.iloadroid.core

import android.content.Context

/**
 * One-shot process init for the native core that requires a real Android
 * [Context] (and therefore cannot go through UniFFI).
 *
 * Must run before any TLS / network call into rust/ios-core. Today that means
 * [IloadroidApp.onCreate], before any [IosCoreViewModel] is constructed.
 */
object NativeInit {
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
     * JNI. Idempotent.
     */
    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initAndroidTls(context.applicationContext)
        initialized = true
    }

    /**
     * JNI: Java_com_classityreal_iloadroid_core_NativeInit_initAndroidTls
     * implemented in rust/ios-core/src/lib.rs.
     */
    private external fun initAndroidTls(context: Context)
}
