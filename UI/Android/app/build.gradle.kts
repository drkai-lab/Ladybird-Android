plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.ladybird.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.ladybird.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-shell"

        // The Ladybird engine (LibWeb/LibJS) is not linked yet.
        // See Documentation/AndroidPort.md for the port status.
        buildConfigField("boolean", "ENGINE_LINKED", "false")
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
}
