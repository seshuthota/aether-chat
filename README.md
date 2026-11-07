# Aether Chat

An Android app for chatting with language models on the phone: pick a GGUF
model, then chat with it on-device on the CPU, the GPU (Vulkan) or the
Hexagon DSP, through the Aether engine (`../aether-infer`, consumed as its
Android library, the AAR).

Nothing leaves the phone except the model download.

**Status: M0–M2 implemented.** The app has the chat screen and `EngineHost`
(M1) and the model library (M2): a pinned catalog, Hugging Face search, a
GGUF header check before downloading, resumable foreground downloads with a
SHA-256 check, import, delete, disk usage, an encrypted Hugging Face token,
and Room tables for models and downloads. M3 (conversations) is next. The
plan is [`PLAN.md`](PLAN.md).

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

## The library

- **Catalog** ([`app/src/main/assets/catalog.json`](app/src/main/assets/catalog.json)):
  six models pinned by repo revision, file name, size and LFS sha256
  (Qwen2.5 0.5B Q4_0/Q4_K_M, SmolLM2 1.7B Q4_K_M and 360M Q8_0, LFM3 1.7B
  Q4_K_M, Gemma 4 E2B Q4_0).
- **Search** the public Hugging Face API for GGUF repos, open a repo and
  see its main files (split parts, `mmproj` and `mtp` heads are filtered).
- **Header check** before downloading: the app reads the GGUF header over
  HTTP Range requests (no tensor data, no vocabulary download) and shows
  family, quantization, context length and the backends that can load it.
- **Downloads** run in a WorkManager foreground worker over unmetered
  networks: pause/resume with `Range`, a live notification with Pause /
  Cancel, SHA-256 checked while writing, and a free-space check.
- **Import** a `.gguf` from the system picker (copied into `files/models/`
  with progress and a hash), **delete** a model, and see disk usage.
- **Hugging Face token** for gated repos, encrypted with an Android
  Keystore key and stored in DataStore; it is only sent to
  `huggingface.co`.

The engine session still comes from the chat screen. Downloads land in
`files/models/`, the app's internal storage (PLAN.md 7.1); `adb push` to
`Android/data/dev.aether.chatapp/files/` is still picked up as a local
model.

## Test

JVM tests (no phone):

```
./gradlew test
```

They cover the GGUF header reader against `gguf_dump --json` from
`gguf-py`, the Hugging Face client against recorded responses, the
downloader over `MockWebServer` (resume, a server that ignores `Range`, a
hash mismatch, a full disk, cancellation), conversation building, stats
formatting, model scanning and the catalog.

Phone checks used so far (iQOO 13, Wi-Fi): catalog download of Qwen2.5
0.5B Q4_0 (409 MB, then a chat at 125 tok/s), SmolLM2 360M Q8_0 (369 MB),
LFM3 pause/resume/cancel with the `.part` continuing from 312 MB to 372 MB,
Hugging Face search, a remote header check, import of a local 135M model,
token save/clear, delete and the R8 release build downloading.

Still pending for M2's review: the 1 GB download with a process kill and an
airplane-mode pause, every catalog model on every listed backend, and the
Room migration test. The instrumented `scripts/phone-test.sh` harness also
needs its model-copy step finished. The phone's network has a broken IPv6
route to Hugging Face; the app prefers IPv4 for that reason.

## Layout

```
app/src/main/java/dev/aether/chatapp/
  AppContainer.kt          process-wide engine, Room, HTTP, repositories
  core/engine/EngineHost   the one engine thread; load, chat, stop
  core/chat/               messages, conversation building, stats format
  core/models/gguf/        header reader and remote Range source
  core/models/hf/          Hugging Face API
  core/models/download/    resumable downloader and its WorkManager worker
  core/models/catalog/     the bundled catalog
  core/data/               Room, token store, model/download repositories
  ui/                      Compose chat and library screens
app/schemas/               exported Room schema
engine/maven/              the pinned engine AAR and its POM
engine/ENGINE.md           engine commit, features, sha256, build date
scripts/pin-engine.sh      build and pin a new AAR
scripts/engine-local.sh    native rebuild + install against a local engine
scripts/phone-test.sh      instrumented tests on the phone (WIP)
```

`gradle.properties` holds the Compose/AGP/Kotlin versions and
`aether.version`; they are kept in step with `aether-infer/android`
(AGP 9.3.1, Gradle 9.6.1, Kotlin 2.4.10, compile SDK 36).
