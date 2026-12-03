import java.util.Properties
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) keystorePropertiesFile.inputStream().use { load(it) }
}

// About-screen facts about the engine. E5 (Aether.version) is not in the AAR
// yet, so the build reads ENGINE.md for the pinned engine (PLAN.md 5, 10.6).
val engineMd = rootProject.file("engine/ENGINE.md")
fun pinnedFact(label: String): String =
    engineMd.takeIf { it.isFile }
        ?.readLines()
        ?.firstOrNull { it.startsWith("- $label:") }
        ?.substringAfter(':')
        ?.trim()
        ?.trim('`')
        ?: "unknown"

// With aether.local in local.properties the app links the engine checkout's
// own build (its prebuilt jniLibs), not the pinned AAR, so ENGINE.md would
// name the wrong engine: describe the checkout instead.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
val localEngine: File? = localProperties.getProperty("aether.local")?.let { rootProject.file(it) }

// Web search's Tavily key. It is built into the APK, so a build with a key
// must not be shared (PLAN.md, web search).
val tavilyApiKey = localProperties.getProperty("tavily.apiKey").orEmpty().trim()
fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

fun git(vararg args: String): String? = localEngine?.let { dir ->
    runCatching {
        providers.exec { commandLine("git", "-C", dir.path, *args) }.standardOutput.asText.get().trim()
    }.getOrNull()
}

fun engineFact(label: String): String {
    if (localEngine == null) return pinnedFact(label)
    return when (label) {
        "Version" -> "local"
        "Engine commit" -> {
            val head = git("rev-parse", "HEAD") ?: "unknown"
            val dirty = git("status", "--porcelain", "--untracked-files=no").orEmpty().isNotEmpty()
            if (dirty) "$head+changes" else head
        }
        "Features" -> "checkout ${localEngine.name}"
        "SHA-256" -> localEngine.resolve("android/aether/src/main/jniLibs/arm64-v8a/libaether.so")
            .takeIf { it.isFile }
            ?.let { file ->
                MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                    .joinToString("") { "%02x".format(it) }
            }
            ?: "unknown"
        else -> "unknown"
    }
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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "ENGINE_VERSION", "\"${engineFact("Version")}\"")
        buildConfigField("String", "ENGINE_COMMIT", "\"${engineFact("Engine commit")}\"")
        buildConfigField("String", "ENGINE_FEATURES", "\"${engineFact("Features")}\"")
        buildConfigField("String", "ENGINE_SHA256", "\"${engineFact("SHA-256")}\"")
        buildConfigField("String", "TAVILY_API_KEY", buildConfigString(tavilyApiKey))
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        // Room's migration test reads the exported schemas as assets.
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }

    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // A real key comes from keystore.properties (kept out of the
            // repository); without one the build is debug-signed.
            signingConfig = if (keystorePropertiesFile.exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    testOptions {
        // Robolectric renders the screens on the PC (ScreenshotTest).
        unitTests.isIncludeAndroidResources = true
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

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Compose 1.8 / Material 3 1.3: the line that compiles against SDK 36,
    // the engine's compileSdk. Move both together (PLAN.md 4.1).
    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    // R8 keeps only the icons the app uses.
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // JavaScript for the agent's run_code tool. The script runs in an
    // isolated process (CodeSandboxService) with Java types hidden.
    implementation("org.mozilla:rhino:1.7.15")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    implementation("dev.aether:aether:${providers.gradleProperty("aether.version").get()}")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Screens rendered to PNG on the PC (ScreenshotTest), no phone needed.
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.room:room-testing:2.8.4")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
