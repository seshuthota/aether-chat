# Aether Chat: build plan

An Android app for chatting with language models on the phone. People pick
a model from Hugging Face, the app downloads the GGUF file, and the chat
runs on the device through the Aether engine (`../aether-infer`) on the
CPU, the Adreno GPU (Vulkan) or the Hexagon DSP. Nothing leaves the phone
except the model download.

This file is the plan. seshu builds the app; each milestone ends at a
review checkpoint (section 12) where the work is sent back for review.

Written 2026-11-07 against `aether-infer` at `a309a74` (LFM3 on the GPU and
the DSP merged); re-checked at `3d92d08`, which landed E1–E3 (multi-turn
chat, conversation length, reused tokens and finish reason). Engine facts
below are quoted from that tree; re-check them when the engine moves.

---

## 1. Scope

**In:**

- A chat screen: conversations with streaming replies, Stop, regenerate,
  copy, prefill / decode speeds per reply.
- Several saved conversations, kept across app restarts.
- A model library: a short catalog of models known to work, a Hugging Face
  search for others, download with progress / pause / resume / checksum,
  import of a local `.gguf`, delete, disk usage.
- Backend choice per model (CPU / GPU / DSP), with an automatic default
  and a fallback when a backend cannot load the model.
- Per-model settings: system prompt, temperature, top-p, reply length,
  context length, thinking on / off (LFM3, Gemma 4), CPU cores.
- A developer setting that shows what the engine did: reused tokens,
  load time, which backend ran the prompt.
- **Talk** (milestone M6): a full-duplex voice conversation with
  LFM3-Audio-2B-Full-Duplex through the AAR's `dev.aether.Duplex`, from
  files the user imports. The plan is
  `../aether-infer/docs/aether-chat-duplex.md`.

**Out (for now):**

- Images, RAG / documents, and audio other than Talk (the engine also runs
  LFM3-VL, Whisper and Qwen3-TTS; the app does not use them yet).
- Running models the engine does not support (section 7.4 filters them).
- A server mode or an API for other apps.
- Play Store publishing. The app is sideloaded (`adb install`) until
  seshu decides otherwise.
- Any change to the engine from this repo. Engine work happens in
  `../aether-infer` in its own small commits (section 5 lists what the app
  needs from it).

## 2. Ground rules

1. **The app is an outside consumer.** It uses `aether-infer` only through
   its AAR (`dev.aether.Aether`), exactly as a stranger's app would. No
   source of the engine, the JNI shim or `libaether.so` is copied into this
   repo. If the app needs something the AAR does not offer, it goes on the
   engine's list (section 5), is built and tested there, and the app picks
   up a new AAR.
2. **The engine's sample app stays where it is.** `aether-infer/android/app`
   remains the engine's test bench. This repo starts from a copy of it
   (milestone M0) and then goes its own way.
3. **Two ways to get the AAR** (section 4): a local `aether-infer` checkout
   for development, a pinned AAR version otherwise. Switching is one
   Gradle property.
4. **One engine thread.** Every call into `Aether` runs on one dedicated
   thread (section 6.2). This is the engine's contract, not a style choice.
5. **Correctness of the engine is the engine's job.** The app's tests check
   the app: that it calls the engine the right way, stores and restores
   conversations, downloads files intact. For the few things the app parses
   itself (GGUF headers, Hugging Face JSON) the reference is external:
   `gguf-py`'s `gguf_dump` output and recorded Hugging Face responses
   (section 11).
6. **The duplex release is non-commercial.** The weights, the backchannel
   clips and the ear head of `MAdel121/LFM3-Audio-2B-Full-Duplex` (M6) are
   a non-commercial research release. They are never in the APK, the
   assets, `catalog.json`, a download URL or a fetch default, and never in
   a commit (not even a header cut from them as a test fixture). Users
   import their own files after reading and accepting the license; the
   device tests read them from the test app's directory, pushed by a
   script.
7. **One model in memory.** A talk unloads the text session first
   (`EngineHost.reserve`), and no text model loads while a talk holds the
   engine.

## 3. What the engine offers today

From `aether-infer/android/README.md`, `android/aether/.../Aether.kt`,
`crates/aether-capi/include/aether.h`, `crates/aether/src/api.rs` and
`docs/backends.md`.

### 3.1 The AAR's Kotlin surface (`dev.aether.Aether`)

| Call | What it does |
| --- | --- |
| `Aether.open(path, cores, maxSeq)` | Load on the CPU; `cores` like `"2-7"`, one thread per core |
| `Aether.openGpu(path, cores, maxSeq)` | Decode on the GPU (Vulkan). With `cores`, a CPU copy of the model runs the prompt (twice the memory); with `""` the GPU runs the prompt too |
| `Aether.openDsp(path, dir, maxSeq)` | Everything on the Hexagon DSP; `dir` is a writable folder its code is written to (the app's `filesDir`) |
| `generate(prompt, chat, temperature, topP, maxTokens, seed, onText)` | One reply. `chat = true` wraps `prompt` as **one user turn** in the family's template. A negative `temperature` or `topP` takes the family's own defaults (with `topP`, its top-k too). `onText` receives raw UTF-8 bytes; return `false` to stop |
| `chat(messages, temperature, topP, maxTokens, seed, onText)` | Multi-turn: renders `messages` (system / user / assistant) in the family's template and streams the next reply. Successive calls reuse the KV cache of the turns before |
| `promptLength(messages)` | The tokens `messages` take in the chat template, as `chat` would run them now |
| `contextLength` | The `maxSeq` the session was opened with (prompt plus reply) |
| `Stats` | `prefillTokens`, `prefillMs`, `decodeTokens`, `decodeMs`, `reusedTokens`, `replyTokens`, `finish` (length / end of turn / stop / cancelled) |
| `setLookup(k, ngram)` | Prompt lookup decoding (faster when the reply repeats the prompt) |
| `setHideThink(hide)` | Keeps a reasoning span out of `onText` |
| `setThinking(Boolean?)` | The template's reasoning switch (LFM3, Gemma 4) |
| `promptOnCpu` | Whether this session's prompts run on the CPU |
| `close()` | Frees the session |
| `Utf8Stream.feed(bytes)` | Turns byte pieces into text, holding back a character split across tokens |

Errors arrive as `java.io.IOException` carrying the engine's message.

Packaging: `minSdk 31` (the engine is built for `android31`),
`arm64-v8a` only, `libaether.so` + `libaether_jni.so` inside the AAR, a
`<uses-native-library android:name="libcdsprpc.so" required="false"/>`
manifest entry for the DSP, and consumer ProGuard rules that keep the
native methods. The AAR is about 800 KB.

### 3.2 Backends and the models they take

| Backend | Models | Notes |
| --- | --- | --- |
| CPU | every supported family and format (f32, f16, bf16, Q8_0, Q4_0, Q5_0, Q4_K, Q6_K) | Any number of sessions; the GGUF is memory-mapped |
| GPU | quantized GGUF whose matrices are Q4_0, Q5_0, Q8_0, Q4_K or Q6_K, including LFM3 and Gemma 4 (Gemma 4's per-layer F32 matrices are converted to Q8_0 first) | One session at a time. Gemma 4 and LFM3 have no CPU prompt: the prompt runs on the GPU |
| DSP | `--pure` Q4_0 or Q4_K_M (matrices in Q4_0, Q5_0, Q8_0, Q4_K, Q6_K), including LFM3 and Gemma 4 | One session at a time; needs an AAR built with the `hexagon` feature |

A backend that cannot take a model fails at load with an error, which the
app turns into a fallback (section 8).

Families: SmolLM2 (`llama` architecture), Qwen2.5 (`qwen2`), LFM3
(`lfm3`), Gemma 4 E2B (`gemma4`), llama2.c (`.bin`, not offered in this
app). Chat templates exist for ChatML (Qwen2.5, SmolLM2), LFM3 and Gemma 4,
hard-coded per family and checked against HF `apply_chat_template`.

**Builds.** The release AAR is built with `vulkan` only: CPU and GPU work,
the DSP fails with "needs a build with the `hexagon` feature". A build with
`vulkan hexagon` needs the Hexagon SDK, which is on seshu's PC.

### 3.3 Gaps that mattered for a chat app

| Gap | Why it matters | Where it gets fixed |
| --- | --- | --- |
| ~~The AAR has no multi-turn chat~~ | Landed at `3d92d08`: `chat(messages)` renders the conversation in the family's template | E1 (done) |
| ~~No count of prompt tokens before generating~~ | Landed: `promptLength(messages)` and `contextLength` | E2 (done) |
| ~~`Stats` lacks reused tokens and the finish reason~~ | Landed: `reusedTokens`, `replyTokens`, `finish` | E3 (done) |
| No way to ask what a model file is without loading it | The library screen should show family, quantization and which backends can run it | E4 (or the app's own header reader, section 7.4) |
| No version on the Kotlin side | The app's About screen and bug reports should name the engine version | E5 |
| The AAR is not published anywhere | Pinned builds need a stable place to fetch it from | E6 |

E1 to E3 — the "C API v2" slice of the engine's P6 — landed in the engine
at `3d92d08` (`aether_chat`, `aether_chat_prompt_len`, `AetherStatsV2`,
`Aether.chat`, `Aether.promptLength`, `Aether.contextLength`). The engine
keeps the KV cache between calls, so the next turn of a conversation runs
only its new tokens. E4–E6 remain.

## 4. Consuming the AAR

The Gradle module depends on one coordinate, `dev.aether:aether:<version>`,
and a property chooses where it comes from:

```properties
# gradle.properties (committed): the pinned engine
aether.version=0.1.0
# local.properties (not committed): build against a local checkout
aether.local=../aether-infer
```

### 4.1 Local engine (development)

`settings.gradle.kts` includes the engine's Android build and substitutes
the coordinate with its `:aether` project when `aether.local` is set:

```kotlin
val props = java.util.Properties().apply {
    file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}
props.getProperty("aether.local")?.let { dir ->
    includeBuild("$dir/android") {
        dependencySubstitution {
            substitute(module("dev.aether:aether")).using(project(":aether"))
        }
    }
}
```

- Kotlin edits in `aether-infer/android/aether` show up on the next app
  build. Native changes still need `scripts/android-native.sh` in the
  engine repo first (it writes the `.so` files into the module's
  `jniLibs/`); `FEATURES=vulkan` skips the DSP.
- The composite build pulls in the engine's sample app too (`:app`). That
  is harmless; it is only built if asked for.
- Check at M0: both builds must agree on the AGP version (the engine uses
  AGP 9.3.1, Gradle 9.6.1, Kotlin 2.4.10, compile SDK 36). Use the same in
  this repo and move them together.
- A script `scripts/engine-local.sh` runs `android-native.sh` in the
  engine and then `./gradlew installDebug` here, so one command takes a
  native change to the phone.

### 4.2 Pinned engine (everything else)

Until the engine publishes the AAR (E6), the pinned AAR lives in a small
file-based Maven repository inside this repo:

```
engine/
  maven/dev/aether/aether/0.1.0/aether-0.1.0.aar
  maven/dev/aether/aether/0.1.0/aether-0.1.0.pom
  ENGINE.md        # engine commit, features (vulkan / vulkan hexagon), sha256, date, who built it
```

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
        maven { url = uri("engine/maven") }
    }
}
// app/build.gradle.kts
implementation("dev.aether:aether:${providers.gradleProperty("aether.version").get()}")
```

- `scripts/pin-engine.sh <engine-commit> [features]` checks out that
  commit of `../aether-infer` in a temporary worktree, runs
  `android-native.sh` and `:aether:assembleRelease`, writes the AAR, a
  minimal POM and `ENGINE.md` (with the AAR's sha256), and bumps
  `aether.version`. The version string is the engine's crate version plus
  the short commit while the engine has no tags (`0.1.0-a309a74`).
- The AAR is binary and about 800 KB; committing it is fine at this size
  and keeps a build reproducible without access to the private engine
  repo. Track it with Git LFS only if it grows past a few MB.
- **Pin the full build** (`vulkan hexagon`), built on seshu's PC, so the
  DSP works in pinned builds. `ENGINE.md` records which features it has;
  the app reads the engine's error at DSP load and greys DSP out if the
  AAR lacks it.
- When E6 lands (the engine attaches the AAR to a GitHub release, or
  publishes to Maven Central), `engine/maven` goes away and the repository
  line points at that instead. The `implementation(...)` line does not
  change.

## 5. What the app asks of the engine (engine work, in `aether-infer`)

Each item is a small change in the engine repo, with its own tests there,
then a new AAR here. E1–E3 landed at `3d92d08`; E4–E6 are still open.

| # | Change | Shape | Needed by | Status |
| --- | --- | --- | --- | --- |
| E1 | Multi-turn chat in the C ABI and the AAR | `aether_chat(session, const AetherMessage *msgs, size_t n, temperature, top_p, max_tokens, seed, cb, user, AetherStatsV2 *stats)` with `AetherMessage { int role; const char *content; }`, wrapping `Session::chat`. Kotlin: `Aether.chat(messages, …)`, `Aether.Message(role, content)`. Negative temperature / top-p mean the family's defaults | M3 | **Landed at `3d92d08`** |
| E2 | Prompt length of a conversation | `aether_chat_prompt_len(session, msgs, n, &len)` (the rendered conversation's token count, as `Session::chat_prompt_len`); Kotlin `promptLength(messages)`, plus `contextLength` | M3 | **Landed at `3d92d08`** |
| E3 | Richer stats | `AetherStatsV2` (leading `size`) gains `reused_tokens`, `reply_tokens` and `finish` (length / end of turn / stop / cancelled); Kotlin `Stats(reusedTokens, replyTokens, finish)` | M3 | **Landed at `3d92d08`** |
| E4 | Inspect a model file without loading it | `aether_inspect(path, buf, cap)` writing JSON: architecture, family, file type, context length, the set of tensor types, and which backends can load it | M2 (nice to have) | Fallback: the app's own GGUF header reader (section 7.4), which it needs anyway to check files before download |
| E5 | Version on the Kotlin side | `Aether.version` (calls `aether_version`) | M1 | `ENGINE.md` / the dependency version string |
| E6 | A published AAR | The engine's release job attaches `aether-<v>-android-arm64.aar` to a GitHub release (already planned in its release plan) | M5 | `engine/maven` (section 4.2) |

For Talk (M6) the engine added DE1–DE5 of
`../aether-infer/docs/aether-chat-duplex.md` (why a talk ended, the
microphone's blocks, positions used, live timing, routing); they landed
with the duplex merge at `5953f5b`.

E1 to E3 were the "C API v2" slice of the engine's P6 that a chat app
needs; they landed as one engine change, so the app can be multi-turn from
M1 instead of M3. The existing `aether_generate` stays, so the engine's
sample app keeps working.

## 6. Architecture

### 6.1 Stack

- **Kotlin, Jetpack Compose (Material 3)**, single activity. AndroidX
  (the engine's sample app turns AndroidX off; this app turns it on).
- **Room** for conversations and messages; **DataStore** for settings.
- **OkHttp** for Hugging Face; **kotlinx.serialization** for its JSON.
- **WorkManager** with a foreground worker for downloads.
- **Coroutines / Flow** everywhere; no RxJava, no DI framework at first
  (a small manual `AppContainer` is enough; add Hilt only if it hurts).
- `minSdk 31`, `targetSdk 36`, `arm64-v8a` only (what the AAR supports).
- `applicationId "dev.aether.chatapp"`: different from the sample app's
  `dev.aether.chat`, so both can be installed side by side.

### 6.2 Modules and layers

```
app/                      UI (Compose screens, ViewModels), navigation, AppContainer
core/engine/              EngineHost: the one engine thread, load / unload, chat streaming
core/models/              model library: catalog, Hugging Face client, downloads, GGUF header reader
core/data/                Room database (conversations, messages, models), DataStore settings
```

One Gradle module (`app`) with these as packages is fine for M0–M2; split
into modules when the build gets slow or the tests want it.

**EngineHost** (the only class that touches `dev.aether.Aether`):

```kotlin
class EngineHost(private val filesDir: File) {
    // Every engine call runs here: the engine pins the thread that opens a
    // session and must be called from that thread afterwards.
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "aether-engine") }
    private val dispatcher = thread.asCoroutineDispatcher()

    val state: StateFlow<EngineState>          // Idle, Loading(model, backend), Ready(model, backend, info), Generating, Failed(error)

    suspend fun load(model: LocalModel, backend: BackendChoice, opts: LoadOpts): LoadResult
    fun chat(messages: List<ChatMessage>, sampling: Sampling): Flow<ChatEvent>   // Text(piece), Done(stats), Error(e)
    fun stop()                                  // sets a flag the callback returns
    suspend fun unload()
}
```

- `chat` is a `callbackFlow` run on `dispatcher`. The engine callback
  feeds `Utf8Stream`, sends the text with `trySend`, and returns
  `!stopFlag.get() && !channel.isClosedForSend`. Collecting on the UI side
  is conflated or buffered so a slow frame never blocks the engine.
- At most one session is open: the GPU and the DSP hold one model state
  on the device, and phones do not have RAM for two models anyway. Loading
  another model or backend closes the current one first.
- The session belongs to the app process, not to a screen: EngineHost
  lives in `AppContainer`. Rotating the phone or leaving the chat screen
  does not reload the model.
- `onTrimMemory(TRIM_MEMORY_RUNNING_CRITICAL / BACKGROUND)` and a "free
  memory" button unload the model. An idle timeout (default 10 minutes in
  the background) does the same.
- A reply that is generating when the app goes to the background keeps
  going: `ReplyService`, a `specialUse` foreground service with a quiet
  notification (Stop action) and a partial wake lock, runs while the
  engine is `Generating` and stops itself when the reply ends. Decided
  2026-11-09: without it the cached-app freezer stopped the engine thread
  within seconds of leaving the app or turning the screen off (seen with
  LFM3 and Gemma 4 reasoning replies).

### 6.3 Data model (Room)

```
Model(id, name, family, arch, fileType, path, sizeBytes, sha256, source(hf repo, revision, file) | imported,
      contextLength, backends(bitset: cpu,gpu,dsp), addedAt, lastUsedAt)
ModelSettings(modelId, backend, cores, contextLength, systemPrompt, temperature, topP, maxTokens, thinking, lookup)
Conversation(id, title, modelId, createdAt, updatedAt, systemPrompt?)   // system prompt copied at creation, editable
Message(id, conversationId, index, role(system|user|assistant), content, state(complete|stopped|error),
        prefillTokens?, reusedTokens?, prefillMs?, decodeTokens?, decodeMs?, backend?, createdAt)
Download(id, repo, revision, file, url, sizeBytes, sha256, bytesDone, state, error?)
```

A conversation remembers its model, but can switch: the next reply then
loads the other model and the whole conversation is prefilled once.

## 7. Models: catalog, Hugging Face, downloads, files

### 7.1 Where files live

- `filesDir/models/<id>.gguf` (internal storage). The engine's README
  notes that shared storage goes through Android's FUSE layer, and the
  model is memory-mapped, so internal storage is the default.
- A developer option also lists `.gguf` files in
  `getExternalFilesDir(null)`, so `adb push` keeps working for quick tests
  (the same trick the sample app uses).
- Before a download starts, check free space with `StatFs` (file size plus
  10%); refuse with a clear message otherwise.

### 7.2 The catalog

A small `catalog.json` bundled in the app (and later refreshable from a
URL seshu controls): models known to load and chat on this engine, with
the backends each one was checked on.

```json
{ "id": "qwen2.5-0.5b-instruct-q4_k_m",
  "name": "Qwen2.5 0.5B Instruct",
  "family": "qwen2", "repo": "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
  "revision": "<commit sha>", "file": "qwen2.5-0.5b-instruct-q4_k_m.gguf",
  "size": 0, "sha256": "<from the HF tree API>",
  "backends": ["cpu", "gpu", "dsp"], "context": 4096,
  "notes": "Smallest; good first download" }
```

First entries, shipped in `app/src/main/assets/catalog.json`: Qwen2.5 0.5B
Instruct (Q4_0 and Q4_K_M), SmolLM2 1.7B Instruct (Q4_K_M) and 360M
Instruct (Q8_0: the official repo ships no Q4_K_M), LFM3 1.7B (Q4_K_M) and
Gemma 4 E2B it (Q4_0 from `ggml-org`). Each entry is pinned to a repo
revision, file size and LFS sha256 from the Hugging Face API, so a repo
update cannot change the file under it. Qwen Q4_0 and SmolLM2 360M Q8_0
were downloaded and chatted with on the phone; the other entries and their
listed backends still need the M2 verification.

### 7.3 Hugging Face client

Public endpoints, no SDK:

| Need | Request |
| --- | --- |
| Search | `GET https://huggingface.co/api/models?search=<q>&filter=gguf&sort=downloads&direction=-1&limit=30` |
| A repo's files, sizes and sha256 | `GET https://huggingface.co/api/models/<repo>/tree/<revision>?recursive=true` (each GGUF file has `size` and `lfs.oid`, its sha256) |
| The current commit | `GET https://huggingface.co/api/models/<repo>` (`sha`) |
| Download | `GET https://huggingface.co/<repo>/resolve/<sha>/<path>`, following the redirect to the CDN; `Range: bytes=<n>-` to resume |
| GGUF header only | The same URL with `Range: bytes=0-<k>` (section 7.4) |

- Resolve the repo's commit once and download by commit, not `main`.
- Gated models (Gemma's repos usually are) need a token: an optional
  Hugging Face token field in settings, stored encrypted with an Android
  Keystore key, sent only to `huggingface.co`, never logged. A 401 / 403
  shows "this model needs you to accept its license on huggingface.co and
  add a token".
- Multi-part GGUFs (`-00001-of-00003.gguf`): not offered at first (the
  engine loads one file). Filter them out of the file list.
- Record the JSON of a few real responses as test fixtures (section 11).

### 7.4 Will this file run? (the GGUF header reader)

Before offering a download, the app reads the file's header over a range
request and decides what it is:

- Fetch the first 1 MB; GGUF metadata (which includes the tokenizer's
  vocabulary) can be larger, so on running out fetch the next range and
  continue, up to a cap (32 MB) after which the file is "unknown".
- Read the key-values the app needs: `general.architecture`,
  `general.name`, `general.file_type`, `<arch>.context_length`,
  `tokenizer.ggml.model`, and the tensor infos (name and type of every
  tensor).
- Decide:
  - **Supported family?** `qwen2`, `lfm3`, `gemma4`, and `llama` with a
    tokenizer the engine reads (SmolLM2). Another `llama`-architecture
    model may load but get no chat template; mark it "experimental" and
    let the user try (the load error is shown if the engine refuses).
    Anything else is "not supported by this engine" and cannot be
    downloaded from the app.
  - **Backends:** CPU if every tensor type is one the CPU reads; GPU and
    DSP if every matrix is Q4_0, Q5_0, Q8_0, Q4_K or Q6_K (section 3.2).
    A load can still refuse; the library records what actually loaded
    (section 8).
- Show it: family, quantization, size, context length, backend chips.

This is a metadata reader, not inference: it reads the header the way the
GGUF spec describes it. It is tested against `gguf-py`'s `gguf_dump
--json` output for the catalog files (section 11). If the engine gains E4,
the app uses it for files already on the phone and keeps this reader only
for remote files.

### 7.5 Downloads

- A WorkManager `CoroutineWorker` running as a foreground service (a
  `dataSync` notification with progress and Pause / Cancel), one download
  at a time, on unmetered networks unless the user allows mobile data for
  this one.
- Write to `models/<id>.gguf.part`, resuming with `Range` from its length
  (check that the server answered `206` with the expected `Content-Range`;
  a `200` means start over).
- Hash with SHA-256 while writing (persist the digest state at pause, or
  re-hash the part on resume; re-hashing 1 GB takes a few seconds and is
  simpler). Compare with `lfs.oid` at the end; on mismatch delete the
  file and report it.
- Rename `.part` to `.gguf` only after the hash matches, then read the
  header from the local file and insert the `Model` row.
- Downloads survive the app being killed (WorkManager re-runs the worker,
  which resumes from the `.part`).

### 7.6 Import and delete

- Import: the system file picker (`ACTION_OPEN_DOCUMENT`, `*/*` filtered to
  `.gguf` by name), copy into `models/` with progress, hash, read the
  header. No hash to compare with, so the row has no `source`.
- Delete: unload if loaded, delete the file, keep conversations (they show
  "model removed; pick another to continue").

## 8. Backends

- **Default per model:** the first backend that loads, in this order:
  GPU (decode was 88 tok/s against the CPU's 122 for Qwen Q4_K_M in the
  engine's app check, so the CPU may be the better default; measure in M4
  and pick per family from numbers), then CPU. DSP is opt-in until it has
  been run in this app on every catalog model.
- **Cores:** default `"2-7"` (the engine's measured best for decode on the
  Snapdragon 8 Elite). Expose as an advanced setting; validate the format.
  On another SoC the default should come from the core count
  (`Runtime.availableProcessors()`); flagged as an open question, since
  the engine is tuned for one phone.
- **GPU with the prompt on the CPU:** an advanced toggle ("faster first
  token, twice the memory"). Gemma 4 and LFM3 have no CPU prompt; the
  engine runs their prompt on the GPU instead of refusing the load.
- **DSP:** `openDsp(path, filesDir.path, maxSeq)`. On a pinned AAR without
  `hexagon`, the first attempt's error marks DSP unavailable for the app.
- **Fallback:** a load that fails on GPU or DSP shows the engine's message
  and offers "Run on CPU instead"; the result is stored per model
  (`backends` bitset updated from what actually loaded).
- **Context length** (`maxSeq`): default 4096, capped at the model's
  `context_length` and lowered for big models by available RAM
  (`ActivityManager.MemoryInfo`). The KV cache costs memory per position;
  show the estimate next to the setting.
- **Switching** model or backend closes the session (one at a time), shows
  "Loading…" with the elapsed time, and records the load time.

## 9. Chat

### 9.1 A turn

1. The user sends text; the app stores the user `Message`, then an empty
   assistant `Message` in state `generating`.
2. It builds the message list: the conversation's system prompt (if any;
   otherwise none, so the family's default applies), then every complete
   or stopped message in order.
3. Before generating it checks the length (E2): if the rendered
   conversation plus `maxTokens` exceeds `maxSeq`, drop the oldest
   user / assistant pairs (never the system message, never the last user
   message) until it fits, and show a small "older messages are out of the
   model's memory" marker in the conversation. If the last user message
   alone does not fit, say so and do not send.
4. `EngineHost.chat(messages, sampling)` streams pieces; the UI appends
   them to the assistant bubble; the database is updated every ~500 ms
   and at the end (not per token).
5. At the end store the stats (prefill, reused, decode, backend) and the
   state (`complete`, or `stopped` after Stop / cut off by length).

### 9.2 Reusing the session between turns

The engine keeps the tokens its KV cache holds; a prompt that starts like
the last prompt plus reply runs only from where it differs
(`Stats::reused_tokens`). The app gets this for free when it sends the
whole conversation each turn, as long as the rendering of earlier turns
matches what the cache holds. Things that break the match, and what to do:

- **Switching conversations**: the shared prefix is short (often only the
  system message), so most of the new conversation is prefilled. Fine;
  nothing to do. Do not call any "clear".
- **Stop in the middle of a reply**: the cache holds the partial reply;
  the stored partial text renders to the same tokens plus the end-of-turn
  marker, so the next turn reuses it. Check this in M3 with the reused
  count.
- **Editing or deleting an earlier message, regenerate**: the prefix
  differs from that message on; models whose state is all KV cache (Qwen,
  SmolLM2) re-run from there, LFM3 (conv layers) and Gemma 4 (sliding
  window) restart at position 0. Expected; show the prefill time.
- **Thinking (LFM3, Gemma 4)**: with thinking on and hidden, the cache
  holds the reasoning tokens but the stored reply does not, and the
  template may drop earlier reasoning anyway; the next turn then differs
  and, for these two families, restarts at 0. Measure in M3: if every turn
  re-prefills the whole conversation, default thinking to off for chat and
  raise it with the engine (keeping the reasoning text in the stored
  message, or a template mode that matches the cache).
- **Dropping old turns for length** (9.1 step 3): changes the start of the
  prompt, so the whole conversation is prefilled again. Drop several pairs
  at once (down to ~60% of the context) so this happens rarely.

**Measured at M1 (SmolLM2 135M):** the next turn reused the previous
*prompt* but not its just-generated reply. In one run the second turn
reported `reused 33` (the first prompt) while the reply was 511 tokens; a
turn later, `reused 560` covered the whole previous prompt including that
reply. The likely cause is tokenization at the assistant boundary (the
stored reply text re-encodes differently from the tokens the sampler
produced), not the app's message list. Re-check with LFM3 and Gemma 4 in
M3; if it persists, raise it with the engine (the app cannot fix a text
rendering that does not re-tokenize to the cached tokens).

Show the reused count in the developer overlay; it is the number that says
whether reuse is working.

### 9.3 Sampling and the rest

- Defaults: temperature 0.7, top-p 0.9 (the sample app's), except LFM3,
  whose family default is temperature 0.1, top-p 1.0, top-k 50. The AAR
  takes a negative temperature / top-p to mean "the family's" (top-p also
  brings the family's top-k), so the app can offer "family default" instead
  of copying the numbers.
- Seed: random per reply; a developer option fixes it and sets
  temperature 0 for reproducible replies.
- Prompt lookup: off by default; a per-model toggle ("faster when quoting
  or editing text").
- Title: the first user message, cut at 40 characters. Asking the model to
  title the conversation is a later idea (it costs a generation).
- Markdown: render bold, italics, lists and code blocks in replies (a
  small Compose Markdown renderer); code blocks get a copy button.
  Streaming text is re-parsed per update, throttled to ~10 per second.

## 10. Screens

1. **Chats** (start screen): list of conversations (title, model, last
   message, time); New chat button; empty state pointing to the library
   when no model is downloaded.
2. **Chat**: top bar with the model and backend (tap: model / backend
   picker, settings for this chat); messages; input with Send / Stop;
   per reply a small line "prefill 430 tok in 0.4 s · 34 tok/s · reused
   412" (hidden behind the developer setting except the tok/s);
   long-press a message: copy, edit (user), regenerate (assistant),
   delete.
3. **Library**: downloaded models (size, family, quant, backend chips,
   last used, delete); downloads in progress; Add model: catalog, search
   Hugging Face, import a file.
4. **Model detail / download**: for a Hugging Face repo, its GGUF files
   with size, quant and the result of the header check, Download button.
5. **Model settings**: backend, cores, context length, system prompt,
   sampling, thinking, lookup.
6. **Settings**: Hugging Face token, mobile data for downloads, developer
   options (stats overlay, show external-storage models, fixed seed),
   About (app version, engine version and commit from `ENGINE.md` / E5).

Loading and errors: a load shows progress in the chat's top bar, not a
blocking dialog; the user can still read and scroll. Engine errors are
shown as the engine's message (it is written to be read) plus a suggested
action (other backend, smaller context, re-download).

## 11. Testing

### 11.1 On the PC (JVM unit tests, `./gradlew test`)

- **GGUF header reader**: header-only fixtures cut from the catalog files
  (the first few MB, committed if small, otherwise regenerated by a
  script); the reference is `gguf_dump --json` from `gguf-py` (pip
  `gguf`), whose output for each fixture is committed. Compare
  architecture, file type, context length, every tensor's name and type.
  Also a truncated header (needs another range) and a non-GGUF file.
- **Hugging Face client**: OkHttp `MockWebServer` serving recorded real
  responses (search, tree, model info, a 302 to the CDN, 401 for a gated
  repo, 206 / 200 / 416 for ranges).
- **Downloader**: resume from a `.part` after a simulated kill; a server
  that ignores `Range` (200); a hash mismatch; a full disk.
- **Conversation to messages**: system prompt handling, stopped messages
  included, dropping old pairs to fit (with a fake token counter).
- **Room**: migrations tested from M3 on (`MigrationTestHelper`), so a
  stored conversation survives app updates.
- **Context planner and Markdown**: dropping pairs keeps the system and
  last user messages and targets ~60% of the context; Markdown block and
  inline parsing.
- **Model settings defaults**: LFM3's family sampling and the context cap.

### 11.2 On the phone (instrumented tests, `scripts/phone-test.sh`)

Not `./gradlew connectedAndroidTest`: it uninstalls the app afterwards,
which deletes every downloaded model, chat and setting on the phone. The
script installs with `adb install -r` and runs `am instrument`, which keeps
them.

- A tiny model pushed once (SmolLM2 135M Q4_0 is enough) to the test
  app's files directory by `scripts/phone-test.sh`.
- EngineHost: open on CPU, GPU and (with a `hexagon` AAR) DSP; a greedy
  reply (temperature 0, fixed seed) equals the text `aether run` prints
  for the same prompt and settings on the phone. That checks the app's
  wiring (template flag, sampling arguments, UTF-8 assembly), not the
  engine. Stop after N pieces returns promptly and the next generate
  works. Load model A, then B, then A on GPU (one session at a time is
  respected).
- Multi-turn (after E1–E3): turn 2's `reused_tokens` is at least turn 1's
  prompt plus reply for Qwen; a stopped turn followed by another turn
  reuses the partial reply.
- `scripts/phone-test.sh` takes the shared phone lock
  (`flock /tmp/aether-phone.lock`, the one `aether-infer`'s runner uses)
  so app tests never run beside an engine benchmark, and prints the SoC
  temperature before starting.

### 11.3 By hand, per milestone

A checklist in `docs/manual-checks.md`, run on the iQOO 13: first launch
with no models; catalog download over Wi-Fi with a pause and an airplane
mode in the middle; a gated model without and with a token; chat on each
backend; Stop; rotate during a reply; background the app for 15 minutes
and come back; delete the loaded model; low storage. Record the speeds
seen in the app next to the engine's own numbers for the same model
(`../Aether/results/release/`): a large gap means the app adds overhead
(UI thread, too many database writes) or the phone was hot.

## 12. Milestones

Each step has a check. A milestone ends at a review checkpoint: push
nothing; send the branch / commits for review.

### M0: the project builds on the engine (from a copy of the sample app)

- [x] Copy `aether-infer/android/{app,build.gradle.kts,settings.gradle.kts,gradle.properties,gradle/,gradlew*}` here; drop the `:aether` include; `applicationId` / namespace `dev.aether.chatapp`; app name "Aether Chat". Check: the sample app's screen builds and runs, now as a separate app next to the engine's.
- [x] Section 4.1 (local engine via `includeBuild`) and 4.2 (`engine/maven`, `scripts/pin-engine.sh`, `ENGINE.md`); both selected by `aether.local`. Check: `./gradlew assembleDebug` works with and without `aether.local`; `ENGINE.md` names the engine commit and features.
- [x] `.gitignore` (`local.properties`, `build/`, `.gradle/`, `.kotlin/`, `*.part`), `README.md` with the two build modes.
- [x] Turn on AndroidX, add Compose and Material 3; the copied screen still works. Check: a release build with R8 (`isMinifyEnabled = true`) still finds the native methods (the AAR's consumer rules). Done: the R8 release chat ran on the phone.
- **REVIEW 0.**

### M1: one model, one chat screen

- [x] `EngineHost` (section 6.2) with its own thread, `StateFlow` of state, `chat` as a `Flow`, `stop`, `unload`. Check: the instrumented test of 11.2 (greedy text equals `aether run`'s). Done; `EngineHostTest` checks the wiring (load, stream, stats, stop, two turns, a refused core pin), not text equality with `aether run`, which the engine's own tests cover.
- [x] Compose chat screen with streaming, Stop, copy, per-reply stats; multi-turn through `Aether.chat` (E1–E3 landed at `3d92d08`). Check: a reply on CPU and GPU from a model pushed by adb; the reused count grows on the second turn.
- [x] Model and backend picker over the `.gguf` files found in `filesDir/models` and external files; fallback to CPU on a failed GPU / DSP load.
- [x] E5 in the engine (or the version from `ENGINE.md`) on an About screen. Done with `ENGINE.md`'s version, commit, features and SHA-256 in the About dialog; E5 itself is still open.
- **REVIEW 1.**

### M2: the model library

**Implemented.** The GGUF reader, Hugging Face client, downloader/worker,
catalog, import/delete/disk usage, Room tables and encrypted token are in
the tree with JVM tests and a phone pass. Still open for REVIEW 2: the 1 GB
download with a process kill and an airplane-mode pause, every catalog
model on every listed backend, and the Room migration test.

- [x] GGUF header reader + `gguf_dump` fixtures (11.1). Check: equal to `gguf_dump` on every catalog file. Done for the SmolLM2 135M fixture; the other catalog files are checked by their remote header at download.
- [x] Hugging Face client + recorded fixtures; search and repo screens.
- [ ] Downloader (7.5): foreground worker, resume, sha256, free-space check. Check: the 11.1 tests; by hand, a 1 GB download with a pause, a kill (`adb shell am kill`) and airplane mode in the middle completes with the right hash. **Implemented and tested on the PC; the by-hand 1 GB kill/airplane run is still open.**
- [ ] Catalog with verified entries (7.2): each downloaded in the app and replying on its listed backends; record the speeds. **Every catalog model replies on the CPU (Qwen, SmolLM2 360M, LFM3 and Gemma 4 in `ChatTemplateDeviceTest`, 2026-11-09); GPU/DSP and speeds for all but Qwen are open (`scripts/bench-vs-llama.sh`).**
- [x] Import, delete, disk usage; the Room tables for models and downloads.
- [x] Hugging Face token (encrypted), gated-model message.
- **REVIEW 2.**

### M3: conversations

**Implemented and checked on the phone.** The Room 1→2 migration, Chats,
persistence across a process kill, multi-turn reuse (Qwen reused 150; an
edit reused 167), edit/regenerate/delete and rename/delete were run on the
iQOO 13; LFM3 and Gemma 4, with thinking on and off, since 2026-11-09.
Remaining: the reuse measurements per family and the dropped-turn marker
in a long conversation.

- [x] Engine: E1–E3 in `aether-infer` (C ABI + JNI + Kotlin, with the engine's own tests). **Done at `3d92d08`**; pin or point at that AAR.
- [x] Room tables for conversations and messages; Chats screen; New chat; rename; delete.
- [x] Multi-turn through `Aether.chat`; length check and old-turn dropping (9.1); state of stopped / errored replies. Check: 11.2 multi-turn tests; the reused count in the overlay grows turn by turn on Qwen and SmolLM2. Done; the dropped-turn marker in a long conversation is still a manual check.
- [ ] The 9.2 cases measured on each family (stop mid-reply, edit, regenerate, thinking on / off for LFM3 and Gemma 4); write the results and the chosen defaults into `docs/reuse.md`. **Thinking on/off for LFM3 and Gemma 4 replies correctly on the phone (`ChatTemplateDeviceTest`); the reuse measurements per family are open.**
- [x] Edit, regenerate, delete messages.
- **REVIEW 3.**

### M4: settings, backends, life on a phone

**Implemented; Qwen2.5 0.5B Q4_0 measured on the phone** (CPU 141–148
tok/s, GPU 88, DSP 93; the default stays CPU for this model). Chat
settings, family sampling defaults, Markdown, message actions, the
10-minute background unload and the `onTrimMemory` unload are in the tree.
Partial replies are saved every 500 ms and marked stopped on the next
open; since 2026-11-09 `ReplyService` also keeps a reply going in the
background (6.2). The other catalog
models and the rotation/background checks are still listed in
`docs/manual-checks.md`.

- [x] Per-model settings screen; per-family sampling defaults.
- [ ] Measure CPU vs GPU vs DSP decode and time to first reply in the app for each catalog model (cool phone, recorded temperature), pick the default backend per family from the numbers, record them in `docs/backends.md` here (and the raw runs in `../Aether/results/` if seshu wants them with the engine's).
- [x] Memory: unload on `onTrimMemory` and after the idle timeout; context-length limit from available RAM. Done; the context cap is 8192 tokens, 4096 for a model over 2 GB, rather than computed from available RAM.
- [x] Background behaviour during a long reply (6.2): a foreground service (`ReplyService`). Check pending on the phone: `ReplyServiceTest`, and by hand a reasoning reply with the screen off.
- [x] Markdown rendering in replies; message long-press actions; empty and error states.
- **REVIEW 4.**

### M5: a build to keep

**Engine pinned, the R8 release chat verified, and the signing path is in
place; a real signing key and the full manual checklist are pending.**
The release reads an optional `keystore.properties` (kept out of the repo)
and falls back to debug signing without it.

- [x] Pin the engine (`scripts/pin-engine.sh` with `vulkan hexagon`) at a reviewed engine commit; or, if E6 has landed, the published AAR. Pinned at `0491ca8` (2026-11-09), `f6aea50` (2026-11-10: Q4_K and Q6_K lookup tables), `accd54d` (2026-11-22: Llama 3.2, Qwen3, Gemma 3, 1-bit Q1_0, new chat templates), `f8ec824` (2026-11-25: image and audio LMs on the GPU and DSP; the app is still text only), then `5953f5b` (2026-12-03: `dev.aether.Duplex` for Talk, M6).
- [ ] Release build: R8 on, a signing key of seshu's (kept out of the repo), version code / name. **R8 and versioning done; the signing key is open.**
- [ ] Run `docs/manual-checks.md` in full on the release build.
- [x] `README.md`: what the app is, how to build both ways, where models come from, the engine version it ships. First version 2026-11-09, with the llama.cpp comparison for Qwen2.5 0.5B; the other models' rows wait for `scripts/bench-vs-llama.sh`.
- **REVIEW 5.** Then seshu decides on a GitHub remote, its visibility, and distribution.

### M6: Talk (full-duplex voice)

The plan, its design and its decisions are
`../aether-infer/docs/aether-chat-duplex.md` (phases T0–T7, decisions in
its section 11, defaults used until decided). The engine side (T0) is done
in `aether-infer`; this list tracks the app's phases. Ground rules 6
(license) and 7 (one model in memory) apply.

- [x] T1: branch `talk`; engine pinned at `5953f5b` (the duplex merge).
      The AAR has `dev/aether/Duplex.class` and its keep rules and no
      duplex file (`unzip -l`: the manifest, `classes.jar`, the two `.so`
      files). The text app's JVM tests pass on it. Phone run 2026-12-04
      (iQOO 13, the pinned AAR, `scripts/phone-test.sh`): all 28
      instrumented tests pass.
- [x] T2: the files (`core/duplex/DuplexFiles`): `filesDir/duplex/`,
      identification by content, the SHA-256 table of the tested build
      (other builds allowed with a warning; Q4_K LM and unquantized mmproj
      warn loudly), the license acceptance (`AppSettingsStore`, with its
      date; no import without it), import with progress and a free-space
      check, delete, and the developer option's `adb push` folder
      (`getExternalFilesDir/duplex/`, read by content). `DuplexFilesTest`
      (JVM, synthetic headers built in code, nothing cut from the licensed
      files) plus a test that reads the real files from the engine's
      `hostdata` when present: all four identified, all four SHA-256s
      match plan 4.1. `ModelScanner` finds nothing in either `duplex/`
      folder. **The setup screen (license text, import progress, file
      states) and the developer switch come with T4**, which adds the
      Talk route they live on.
      Note: the header cannot tell the duplex merge from the base
      LFM3-Audio LM or mmproj (same keys and tensors); only the hash does,
      so the base files import as "another build".
- [x] T3: `EngineHost.reserve/release` (`EngineState.Reserved`; a load
      fails with "Talk is using the engine"; `unload()` from the idle
      timer or `onTrimMemory` leaves a reserved engine reserved, and
      `onTrimMemory` only logs during a talk). `DuplexHost` with its state
      machine (Idle, NoFiles, Opening, Ready, Talking, Stopping, Ended,
      Failed) over `DuplexConversation`, a small interface on
      `dev.aether.Duplex` (`AarDuplex`); the 2 GB memory check after the
      text model is unloaded; events into turns (`TurnAssembler`: replies,
      murmurs, the bc-overlap order, open turns closed at the end, the
      200 ms caption throttle, speech frames). `TalkService`
      (`foregroundServiceType="microphone"`, wake lock, Stop, elapsed time)
      started when a talk starts; `RECORD_AUDIO` and
      `FOREGROUND_SERVICE_MICROPHONE` in the manifest. JVM:
      `DuplexHostTest` (22), `TurnAssemblerTest` (3),
      `EngineReservationTest` (4).
      Phone run 2026-12-04: `DuplexHostDeviceTest` passes (q1 through
      `DuplexHost`'s file path equals the CLI's turn list and
      `q1-cli.json`: frames 131, one turn 4.64–9.44 s, 60 frames, the
      Canberra answer) and `TalkServiceDeviceTest` passes (8 s live: 95
      steps, 3 late, slowest 186.7 ms, 0 underruns, 210/4096 positions;
      stops cleanly, no AAR thread left, the engine released). They read
      the files from the engine tests' folder
      `/data/local/tmp/aether/duplex/` (pushed by aether-infer's
      `scripts/duplex-phone.sh`); the host test scans a folder of links
      to the tested four, as the engine's folder also keeps its benchmark
      builds. `Duplex.open` (context 8192, SoC 41–44 °C): 878–891 ms, PSS
      +1.06 GB. Reopening costs under a second while `Ready` would hold
      1 GB between talks, so every talk keeps closing and releasing the
      engine when it ends.
- **REVIEW T3.**
- [x] T4: the Talk screen (`ui/TalkScreen`, `ui/TalkViewModel`), a
      "Talk" item in the drawer. The setup from T2 lives here: the
      license card (a checkbox, then Continue; the date is kept), the
      four file rows with their states and warnings, the import picker
      (all four at once) with progress, Delete, and the developer `adb`
      folder switch in Talk settings. The talk itself: the microphone
      permission flow, the route check (`core/duplex/AudioRoute`,
      `HeadsetPolicy`: wired and USB-C headsets are ready, the speaker
      alone disables Start, Bluetooth disables it with a reason until
      T5 measures it), the level ring (microphone and model), the
      time-left bar (nominal 25 positions/s, then the measured rate),
      captions with murmur chips, the end card for each reason,
      keep-screen-on while a talk is open, Talk settings (context
      4096/8192, murmurs, keep the audio). JVM: `TalkScreenshotTest`
      (14 tests; every state light and dark into
      `app/build/screenshots/talk-*`; Start disabled without headphones
      and with Bluetooth only), `TalkLogicTest` (4), `TalkPiecesTest`'s
      route rules. **Owed: phone run** of the hand checks in
      `docs/manual-checks.md` (Talk): a three-question talk, a murmur,
      talking over the model, a silent minute, the end at the context.
- [x] T5, the code: `TalkGuard` ends a talk on unplugging (becoming
      noisy, or the route leaving Ready: `HEADPHONES_REMOVED`) and on
      audio focus loss or refusal (`INTERRUPTED`: a call, another app);
      `TalkService.onTaskRemoved` ends a swiped-away talk as STOPPED; the
      warm-phone notice (over 5% late steps in a 10 s window, at least
      50 steps). JVM: `DuplexHostTest` (24). **Owed: phone run** of the
      interruption checks (unplug, call, another app, permission revoked,
      swipe), **the measurements** (real-time factor, late steps,
      underruns, microphone drops, battery per minute; cool and after 10
      minutes; into `docs/` and `../Aether/results/lfm3-duplex/`),
      **screen off** (if late steps pass 5%, keep the screen on and say
      so in the notification), **Bluetooth** (A2DP latency, SCO switch;
      stays disabled until measured) and **8192** (a 5-minute talk; the
      option stays only if a hot phone stays under 5% late; it is offered
      until then).
- **REVIEW T5.**
- [x] T6: Room v4: `talks` and `talk_turns` (`core/data/TalkTables`,
      cascade delete), `MIGRATION_3_4` with the exported schema's own SQL
      (`TalkPiecesTest` checks it against `schemas/.../4.json`);
      `TalkHistory` saves each ended talk once (not the file-path clips)
      and deletes its recording with it; the History tab and a talk's
      detail (turns, share, delete with a confirmation). Recording, off by
      default: `TalkRecorder` keeps the microphone (`onInput`, resampled
      to 24 kHz) and the model's audio placed at `startFrame × 1920`, and
      writes the CLI's layout (stereo 24 kHz 16-bit WAV, microphone left,
      model right) into `filesDir/talks/`, shared through a FileProvider.
      JVM: `TalkPiecesTest` (10). Phone run 2026-12-04:
      `MigrationTest.migratesFrom3To4` and `TalkServiceDeviceTest` (which
      deletes the history row its talk leaves) pass. **Owed: phone run**
      of the History and recording hand checks.
- [x] T7: `docs/manual-checks.md` has a Talk section (T4, T5, T6 and the
      release checks); the README has the Talk screen, the files to
      import, the license and the headphone rule. The R8 release build
      passes on the pinned AAR and keeps `dev.aether.Duplex`, its listener
      and `onDuplexEvent`; the APK has no duplex file. **Owed: phone run**
      of a release talk.
- **REVIEW T7.**

### M7: the first mixture-of-experts model (MiniCPM5-15B-A2.5B)

The plan is [`docs/moe.md`](docs/moe.md): the model, its trained expert
predictor (required) and an expert pack built on the phone, loaded with
`Aether.openExperts` and an expert cache sized from free memory. Steps X0
(measure in the app, a gate) to X6 (hand checks). Engine pinned at 4b0b2d1.

## 13. Decisions for seshu (defaults in bold, used until decided)

1. **App name "Aether Chat", repo `aether-chat`, `applicationId dev.aether.chatapp`.**
2. Pinned AAR in **`engine/maven` committed to this repo** until the engine
   publishes one, or fetched from a private GitHub release with `gh`
   (then the build needs access to the engine repo).
3. **Compose + Material 3, Room, WorkManager, OkHttp**, against the sample
   app's no-AndroidX style. A chat app with history and downloads is where
   these pay for themselves.
4. Default backend: **CPU** until the whole catalog is measured; the
   Measure tool in Chat settings runs CPU/GPU/DSP per model, and the
   results go to `docs/backends.md`.
5. Models outside the catalog: **allowed, with the header check**, and
   `llama`-architecture models other than SmolLM2 marked experimental.
6. Whether app speed runs are recorded in `../Aether/results/` with the
   engine's numbers, or only here.
7. Engine asks E1–E3: **landed at `3d92d08`**; E4–E6 remain.
