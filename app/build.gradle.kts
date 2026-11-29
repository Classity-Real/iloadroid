plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// --- rust/ios-core: the real Apple-ID auth + device-install core --------
//
// isideload (github.com/nab138/isideload) does the actual GrandSlam/SRP
// login, 2FA and anisette work, plus app signing/install over usbmuxd. See
// rust/ios-core/src/lib.rs for what this wraps and what it still needs
// (a usbmuxd-compatible daemon reachable on-device for installs).
//
// Requires: `rustup target add aarch64-linux-android` and `cargo install
// cargo-ndk` locally (CI installs both -- see .github/workflows/build.yml).
// Declared before `android {}` since that block references these paths.

val rustIosCoreDir = rootDir.resolve("rust/ios-core")
val rustJniLibsDir = layout.buildDirectory.dir("rustJniLibs")
val uniffiOutDir = layout.buildDirectory.dir("generated/uniffi/java")

// arm64 covers essentially every real iOS-sideloading-capable Android phone;
// add more ABIs here later if emulator/x86_64 support is needed.
val cargoNdkTargets = listOf("arm64-v8a")

// Keep the Android AAR version of rustls-platform-verifier identical to
// whatever Cargo.lock resolved for the Rust crate. Runtime crashes happen
// if the two sides drift across a SemVer boundary.
abstract class RustlsVersion : ValueSource<String, RustlsVersion.Params> {
    interface Params : ValueSourceParameters {
        val lockFile: RegularFileProperty
    }

    companion object {
        const val CRATE_NAME = "rustls-platform-verifier-android"
    }

    override fun obtain(): String {
        val version = parameters.lockFile.get().asFile.readLines().let { lines ->
            val nameIdx = lines.indexOfFirst { it.trim() == "name = \"$CRATE_NAME\"" }
            if (nameIdx < 0) {
                null
            } else {
                lines.drop(nameIdx + 1)
                    .firstOrNull { it.trimStart().startsWith("version = ") }
                    ?.substringAfter('"', "")
                    ?.substringBefore('"', "")
                    ?.takeIf { it.isNotEmpty() }
            }
        }
        return version ?: error("$CRATE_NAME not found in Cargo.lock")
    }
}

val rustlsPlatformVerifierVersion = providers.of(RustlsVersion::class.java) {
    parameters.lockFile.set(rootDir.resolve("rust/ios-core/Cargo.lock"))
}

configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.rustls" && requested.name == "rustls-platform-verifier") {
            useVersion(rustlsPlatformVerifierVersion.get())
            because(
                "native component version must be identical to version of ${RustlsVersion.CRATE_NAME}"
            )
        }
    }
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

    sourceSets {
        getByName("main") {
            // UniFFI-generated Kotlin bindings for rust/ios-core (regenerated
            // by generateUniffiBindings below; not checked in). AGP 9's
            // SourceSet API rejects Providers here, so resolve to a File.
            kotlin.srcDir(uniffiOutDir.get().asFile)
            // Real per-ABI .so files built by cargoBuildIosCore. Not checked
            // in either -- they're rebuilt from rust/ios-core every time.
            jniLibs.srcDir(rustJniLibsDir.get().asFile)
        }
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
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // Override BOM: 1.4.0 keeps MaterialExpressiveTheme internal;
    // 1.5.0-beta02 makes the Expressive theme public/stable.
    implementation("androidx.compose.material3:material3:1.5.0-beta02")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("com.github.topjohnwu.libsu:core:6.0.0")

    // UniFFI's generated Kotlin bindings call into the native library
    // through JNA.
    implementation("net.java.dev.jna:jna:5.14.0@aar")

    // Kotlin companion for rustls-platform-verifier. Version is forced to
    // match Cargo.lock by the ValueSource + resolutionStrategy above.
    implementation("org.rustls:rustls-platform-verifier")

    debugImplementation("androidx.compose.ui:ui-tooling")
}

val cargoBuildIosCore = tasks.register<Exec>("cargoBuildIosCore") {
    description = "Cross-compiles rust/ios-core for Android via cargo-ndk"
    workingDir = rustIosCoreDir
    inputs.dir(rustIosCoreDir.resolve("src"))
    inputs.file(rustIosCoreDir.resolve("Cargo.toml"))
    outputs.dir(rustJniLibsDir)
    commandLine(
        listOf("cargo", "ndk") +
            cargoNdkTargets.flatMap { listOf("-t", it) } +
            listOf("-o", rustJniLibsDir.get().asFile.path, "build", "--release", "--lib")
    )
}

val cargoBuildIosCoreHost = tasks.register<Exec>("cargoBuildIosCoreHost") {
    description = "Builds rust/ios-core for the host, purely so uniffi-bindgen " +
        "has a built library to read UniFFI metadata out of"
    workingDir = rustIosCoreDir
    inputs.dir(rustIosCoreDir.resolve("src"))
    inputs.file(rustIosCoreDir.resolve("Cargo.toml"))
    outputs.file(rustIosCoreDir.resolve("target/debug/libios_core.so"))
    commandLine("cargo", "build", "--lib")
}

val generateUniffiBindings = tasks.register<Exec>("generateUniffiBindings") {
    description = "Generates Kotlin bindings from the built ios_core library"
    // uniffi-bindgen reads metadata out of a *built* library -- any target
    // works (even host), since it only inspects the embedded UniFFI
    // scaffolding, not the machine code. The host build above is quicker
    // than depending on the cross-compiled Android cdylib for this.
    dependsOn(cargoBuildIosCoreHost)
    workingDir = rustIosCoreDir
    val hostLib = rustIosCoreDir.resolve("target/debug/libios_core.so")
    inputs.dir(rustIosCoreDir.resolve("src"))
    outputs.dir(uniffiOutDir)
    commandLine(
        "cargo", "run", "--bin", "uniffi-bindgen", "--",
        "generate",
        "--library", hostLib.path,
        "--language", "kotlin",
        "--out-dir", uniffiOutDir.get().asFile.path,
    )
}

tasks.matching { it.name == "preBuild" }.configureEach {
    // generateUniffiBindings supplies the Kotlin sources, cargoBuildIosCore
    // the per-ABI .so files -- both are consumed as plain Files above (not
    // Providers), so wire them in explicitly rather than relying on
    // automatic task-dependency inference from the source set.
    dependsOn(generateUniffiBindings, cargoBuildIosCore)
}
