# Aether Chat

An Android app for chatting with language models on the phone: pick a GGUF
model, then chat with it on-device on the CPU, the GPU (Vulkan) or the
Hexagon DSP, through the Aether engine (`../aether-infer`, consumed as its
Android library, the AAR).

Nothing leaves the phone except the model download.

**Status: M0 and M1 implemented.** The app runs multi-turn chats with
streaming, Stop, copy, per-reply stats, a model/backend picker and CPU
fallback, and an About screen with the pinned engine facts. The M1 phone
checks (the instrumented test and the golden `aether run` comparison) are
pending a device. M2 is the model library. The plan is [`PLAN.md`](PLAN.md).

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

## Use

The app lists `.gguf` files in `files/models/`, `files/` and
`Android/data/dev.aether.chatapp/files/`; the shared folder is easiest for
`adb`:

```
adb push model.gguf /sdcard/Android/data/dev.aether.chatapp/files/
```

Pick a model and a backend with the chips in the top bar. GPU and DSP fall
back to the CPU when the engine refuses the model, and the notice above the
input says so. Long-press a reply to copy it; New starts a fresh
conversation. The model stays loaded across rotation and while the chat is
open (one session at a time).

The engine's sample app (`dev.aether.chat`) and this one
(`dev.aether.chatapp`) can be installed side by side.

## Test

JVM tests (no phone): GGUF-free chat logic, stats formatting and model
scanning.

```
./gradlew test
```

Phone tests: pushes SmolLM2 135M Q4_0 (or the file given as an argument) to
the app's external files, takes the shared phone lock, then runs the
instrumented EngineHost test.

```
scripts/phone-test.sh [model.gguf]
```

The engine's sample screen is no longer part of the app; M0's proof that
the AAR/JNI works is the M1 test plus the release build that keeps the
native methods.

## Layout

```
app/src/main/java/dev/aether/chatapp/
  AppContainer.kt          process-wide EngineHost
  core/engine/EngineHost   the one engine thread; load, chat, stop
  core/chat/               messages, conversation building, stats format
  core/models/             .gguf scanning
  ui/                      Compose chat screen and ViewModel
engine/maven/              the pinned engine AAR and its POM
engine/ENGINE.md           engine commit, features, sha256, build date
scripts/pin-engine.sh      build and pin a new AAR
scripts/engine-local.sh    native rebuild + install against a local engine
scripts/phone-test.sh      instrumented tests on the phone
```

`gradle.properties` holds the Compose/AGP/Kotlin versions and
`aether.version`; they are kept in step with `aether-infer/android`
(AGP 9.3.1, Gradle 9.6.1, Kotlin 2.4.10, compile SDK 36).
