pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
        // Hosts the Android AAR companion for rustls-platform-verifier.
        // Version is forced to match Cargo.lock via the ValueSource in
        // app/build.gradle.kts so the native + Kotlin pieces cannot drift.
        maven {
            url = uri(
                "https://github.com/rustls/rustls-platform-verifier/raw/maven-archive/android-release-support/maven/"
            )
        }
    }
}

rootProject.name = "iloadroid"
include(":app")
