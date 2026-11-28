plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.classityreal.iloadroid"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.classityreal.iloadroid"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    // 2026.09.00+ is required: that's the first BOM aligned to material3 1.4.0,
    // the release that stabilized MaterialExpressiveTheme. Pinning an older BOM
    // while also forcing a newer material3 version (as before) put two
    // incompatible material3 artifacts on the classpath and broke symbol
    // resolution ("it is internal in file").
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Root access, used for the device/install layer once that part is built
    implementation("com.github.topjohnwu.libsu:core:6.0.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
