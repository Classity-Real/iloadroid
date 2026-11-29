# Add project specific ProGuard rules here.

# rustls-platform-verifier Android companion (JNI + TrustManager glue).
# Keep if minify is ever enabled on release builds.
-keep,includedescriptorclasses class org.rustls.platformverifier.** { *; }
