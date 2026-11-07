plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.aether.chatapp"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.aether.chatapp"
        // Matches the NDK target the engine is built for (android31).
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Sideloaded builds only (PLAN.md 1). A real key comes at M5.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // The native libraries come from the engine AAR (its jniLibs).
    packaging {
        jniLibs {
            useLegacyPackaging = false
            // Already stripped by the engine's script.
            keepDebugSymbols += "**/*.so"
        }
    }
}

dependencies {
    // Compose 1.8 / Material 3 1.3: the line that compiles against SDK 36,
    // the engine's compileSdk. Move both together (PLAN.md 4.1).
    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")

    implementation("dev.aether:aether:${providers.gradleProperty("aether.version").get()}")
}
