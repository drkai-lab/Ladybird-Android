plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.ladybird.android"
    compileSdk = 35

    // youtubedl-android executes binaries out of the native library
    // directory, so the .so files must be extracted on install. The
    // LibWeb engine services ship the same way (libladybird-*.so,
    // fetched by the Android workflow from the engine release) and
    // are real executables, so the packager must not strip them.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libladybird-*.so"
        }
    }

    defaultConfig {
        applicationId = "org.ladybird.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 34
        versionName = "0.5.27"

        // Interim browsing engine: GeckoView (Mozilla Gecko). The Ladybird
        // engine (LibWeb/LibJS) is not linked yet; see
        // Documentation/AndroidPort.md for the port status and why GeckoView
        // is used in the meantime.
        buildConfigField("boolean", "ENGINE_LINKED", "false")
    }

    // One APK per ABI. GeckoView's native libraries are ~120MB per
    // ABI compressed, so the old single APK carried both the phone
    // (arm64) and emulator (x86_64) builds and weighed ~290MB —
    // ~380MB once the LibWeb engine joined. Releases ship the
    // "phone" flavor; "emu" exists only for the x86_64 emulator
    // used in development testing.
    flavorDimensions += "abi"
    productFlavors {
        create("phone") {
            dimension = "abi"
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
        create("emu") {
            dimension = "abi"
            ndk {
                abiFilters += listOf("x86_64")
            }
        }
    }

    // Fixed debug keystore committed at UI/Android/debug.keystore.
    // Without this, every CI run signs with a fresh ephemeral debug key
    // and Android refuses to install the new APK over the previous one
    // ("App not installed" / signature conflict). This key is debug-only,
    // its password is public by design, and it must never sign releases.
    signingConfigs {
        create("ciDebug") {
            storeFile = rootProject.file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("ciDebug")
        }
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
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    // Native (JNI) build of the engine bridge stub is opt-in:
    //   gradle :app:assembleDebug -Pladybird.native=true
    // It additionally requires the Android NDK and only builds the stub in
    // src/main/cpp, which reports the engine as unavailable. It does NOT
    // build LibWeb yet.
    if (project.hasProperty("ladybird.native")) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
        defaultConfig {
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("org.mozilla.geckoview:geckoview:138.0.20250517143237")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    // yt-dlp for Android (OSS, junkfood02 fork of youtubedl-android;
    // the yt-dlp binary itself updates at runtime without an app update)
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
