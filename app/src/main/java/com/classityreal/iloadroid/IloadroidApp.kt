package com.classityreal.iloadroid

import android.app.Application
import com.classityreal.iloadroid.core.NativeInit

/**
 * Application entry point. Runs native TLS trust-store init before any
 * network path in rust/ios-core can touch rustls-platform-verifier.
 */
class IloadroidApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Must run before IosCoreViewModel / AppleLoginSession build any
        // TLS client, or sign-in fails with:
        //   rustls-platform-verifier could not load extra certs
        NativeInit.init(this)
    }
}
