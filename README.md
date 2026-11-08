# Aether Chat

An Android app for chatting with language models on the phone: pick a GGUF
model, then chat with it on-device on the CPU, the GPU (Vulkan) or the
Hexagon DSP, through the Aether engine (`../aether-infer`, consumed as its
Android library, the AAR).

Nothing leaves the phone except the model download.

**Status: M0–M5 implemented and checked on the iQOO 13.** The Room 1→2
migration, Chats/Chat persistence across a process kill, multi-turn reuse
(Qwen reused 150, edit 167), edit/regenerate/delete, rename/delete,
per-model settings, the CPU/GPU/DSP Measure tool and the R8 release chat
were run on the phone. The 3 instrumented tests (EngineHost wiring and the
migration) pass. Remaining manual checks (1 GB kill/airplane download,
every catalog model on every backend, rotation/background/low storage, a
real release key) are listed in
[`docs/manual-checks.md`](docs/manual-checks.md). The plan is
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

**Release signing:**

```
# keystore.properties (not committed)
storeFile=/path/to/aether-chat.jks
storePassword=...
keyAlias=...
keyPassword=...
```

With that file `./gradlew assembleRelease` is signed with it; without it
the R8 release falls back to the debug key. `assembleRelease` has R8 on
and resource shrinking.

## The app

- **Chats** is the start screen: saved conversations, New chat, rename,
  delete, last message and model.
- **Chat** streams replies, Stop, per-reply stats (prefill, decode tok/s,
  reused, finish, backend), Markdown (bold/italic/lists/code with Copy),
  long-press Copy / Edit / Regenerate / Delete, and a notice when older
  messages are dropped for context.
- **Settings** per model: backend, cores, context length (capped at 8192, or 4096 for a model over 2 GB), system prompt, temperature/top-p, max reply tokens,
  thinking (family / off / on), prompt lookup, fixed seed, and the family
  sampling defaults (LFM3 uses its own). "Measure" runs CPU/GPU/DSP and
  reports load/prefill/decode; "Unload" frees the session.
- **Library**: the pinned catalog, Hugging Face search, a remote GGUF
  header check, resumable foreground downloads with a SHA-256 check and
  free-space check, mobile-data toggle, import, delete, disk usage, an
  encrypted Hugging Face token, and "Free model memory".
- **Memory**: the model unloads after 10 minutes in the background and on
  `onTrimMemory` critical/background. There is no foreground service for
  replies: partial replies are saved every 500 ms and marked stopped on
  the next open.

The catalog ([`app/src/main/assets/catalog.json`](app/src/main/assets/catalog.json))
pins six models by repo revision, size and LFS sha256 (Qwen2.5 0.5B
Q4_0/Q4_K_M, SmolLM2 1.7B Q4_K_M and 360M Q8_0, LFM3 1.7B Q4_K_M, Gemma
4 E2B Q4_0). Downloads land in `files/models/`; `adb push` to
`Android/data/dev.aether.chatapp/files/` is still scanned as a local model.
Split GGUFs are not offered, including on import.

The HTTP clients prefer IPv4: the test phone's IPv6 route to Hugging Face
times out while IPv4 works, and this made the download/search start
immediately.

## Test

```
./gradlew test
```

46 JVM tests cover the GGUF reader against `gguf_dump --json` (`gguf-py`),
the Hugging Face client against recorded responses, the downloader over
`MockWebServer` (resume, a server that ignores `Range`, a hash mismatch, a
full disk, cancellation), conversation building, the context planner,
Markdown parsing, stats formatting, model scanning and the catalog.

`./gradlew connectedAndroidTest` (or `scripts/phone-test.sh`) includes the EngineHost wiring tests and a Room 1→2
migration test. The schema is exported in `app/schemas/`.

Phone runs (iQOO 13, Wi-Fi): Qwen2.5 0.5B Q4_0 and SmolLM2 360M Q8_0
downloads (409/369 MB), LFM3 pause/resume/cancel (`.part` 312→372 MB),
search and a remote header check, import, token save/clear, delete.
M3–M5: the v1→v2 Room migration, Chats/New chat, persistence across a
process kill, multi-turn reuse, edit/regenerate/delete, rename/delete,
settings, Measure (Qwen CPU 141/148, GPU 88, DSP 93 tok/s) and the R8
release chat. The phone's broken IPv6 route to Hugging Face is handled by
an IPv4-first DNS. See [`docs/backends.md`](docs/backends.md) and
[`docs/reuse.md`](docs/reuse.md).

Still pending: the 1 GB kill/airplane download, every catalog model on
every listed backend, the remaining rotation/background/low-storage manual
checks in `docs/manual-checks.md`, and a real signing key.

## Layout

```
app/src/main/java/dev/aether/chatapp/
  AppContainer.kt          process-wide engine, Room, HTTP, repositories
  AetherChatApp.kt         Application, lifecycle memory policy (in AppContainer.kt)
  core/engine/EngineHost   the one engine thread; load, chat, stop, promptLength
  core/chat/               messages, context planner, stats format
  core/models/gguf/        header reader and remote Range source
  core/models/hf/          Hugging Face API
  core/models/download/    resumable downloader and its WorkManager worker
  core/models/catalog/     the bundled catalog
  core/data/               Room (models, downloads, conversations, settings),
                           token store, repositories
  ui/                      Chats, Chat, Library, Markdown and settings
app/schemas/               exported Room schemas (1 and 2)
docs/                      manual checks, reuse notes, backend measurements
engine/maven/              the pinned engine AAR and its POM
engine/ENGINE.md           engine commit, features, sha256, build date
scripts/pin-engine.sh      build and pin a new AAR
scripts/engine-local.sh    native rebuild + install against a local engine
scripts/phone-test.sh      engine + migration tests on the phone
```

`gradle.properties` holds the Compose/AGP/Kotlin versions and
`aether.version`; they are kept in step with `aether-infer/android`
(AGP 9.3.1, Gradle 9.6.1, Kotlin 2.4.10, compile SDK 36).
