# Aether Chat

An Android app for chatting with language models on the phone: pick a GGUF
model, then chat with it on-device on the CPU, the GPU (Vulkan) or the
Hexagon DSP, through the Aether engine (`../aether-infer`, consumed as its
Android library, the AAR).

Nothing leaves the phone except the model download.

**Status: M0.** The engine's sample screen runs as this app, under the
separate id `dev.aether.chatapp`, with Compose and Material 3 turned on.
M1 replaces it with `EngineHost` and the Compose chat screen. The plan is
[`PLAN.md`](PLAN.md).

## Build

Needs JDK 21, Android SDK platform 36, and an arm64 phone (the AAR is
`arm64-v8a`, `minSdk 31`).

**Pinned engine (default):**

```
./gradlew assembleDebug
```

The app depends on `dev.aether:aether:<aether.version>` from
`engine/maven`; the commit, features and AAR sha256 are in
[`engine/ENGINE.md`](engine/ENGINE.md).

**Local engine (development):**

```
# local.properties
sdk.dir=...
aether.local=../aether-infer
```

`settings.gradle.kts` then substitutes the `dev.aether:aether` coordinate
with the engine's `:aether` project, so Kotlin changes in
`../aether-infer/android/aether` show up on the next build. Native changes
need the engine's script first:

```
scripts/engine-local.sh     # android-native.sh in the engine, then installDebug here
```

**Pin a new engine:**

```
scripts/pin-engine.sh <commit> "vulkan hexagon"
```

builds the AAR at that commit in a temporary worktree, writes it and
`ENGINE.md` into `engine/`, and bumps `aether.version`. Pass `vulkan` as
the features on a machine without the Hexagon SDK; DSP then fails to load
and the app disables it.

`./gradlew assembleRelease` is the R8 build (debug-signed until M5).

## Run the M0 bench screen

It lists `.gguf` files in the app's internal `files/` and in
`Android/data/dev.aether.chatapp/files/`; the shared folder is easiest for
`adb`:

```
adb push model.gguf /sdcard/Android/data/dev.aether.chatapp/files/
```

The engine's sample app (`dev.aether.chat`) and this one
(`dev.aether.chatapp`) can be installed side by side.

## Layout

```
app/                 the Android app (Compose, `dev.aether.chatapp`)
engine/maven/        the pinned engine AAR and its POM
engine/ENGINE.md     engine commit, features, sha256, build date
scripts/pin-engine.sh    build and pin a new AAR
scripts/engine-local.sh  native rebuild + install against a local engine
```

`gradle.properties` holds the compose/AGP/Kotlin versions and
`aether.version`; they are kept in step with `aether-infer/android`
(AGP 9.3.1, Gradle 9.6.1, Kotlin 2.4.10, compile SDK 36).
