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
        // The pinned engine AAR (see engine/ENGINE.md). Goes away when the
        // engine publishes one (PLAN.md E6).
        maven { url = uri("engine/maven") }
    }
}

rootProject.name = "aether-chat"
include(":app")

// Development against a local engine checkout: put
//   aether.local=../aether-infer
// in local.properties. The coordinate dev.aether:aether then resolves to
// the engine's :aether project instead of engine/maven.
val localProperties = java.util.Properties().apply {
    file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}
// AETHER_PINNED=1 ignores it for one build: the engine the app ships with.
val pinned = providers.environmentVariable("AETHER_PINNED").orNull == "1"
localProperties.getProperty("aether.local")?.takeUnless { pinned }?.let { path ->
    val dir = file(path)
    require(dir.isDirectory) { "aether.local=$path is not a directory (from local.properties)" }
    val android = File(dir, "android")
    require(File(android, "settings.gradle.kts").isFile) {
        "aether.local=$path has no android/settings.gradle.kts"
    }
    includeBuild(android) {
        dependencySubstitution {
            substitute(module("dev.aether:aether")).using(project(":aether"))
        }
    }
}
