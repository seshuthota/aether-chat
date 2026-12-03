# Aether Chat

An Android app for chatting with small language models entirely on your
phone. Pick a model from the catalog (or any compatible GGUF file), and the
app runs it on the phone's CPU, GPU or Hexagon DSP through the
Aether engine (`aether-infer`, a private repository for now). Nothing
leaves the phone except the model download.

- **Chats** that persist, with streaming replies, Stop, edit, regenerate,
  Markdown, and per-reply stats (prefill and decode speed, tokens reused
  from the previous turn).
- **Each model's own chat template** and recommended sampling, read from
  the model file, so Qwen, SmolLM2, LFM3 and Gemma 4 each answer as
  themselves. A model's reasoning (LFM3, Gemma 4 with thinking on) stays
  hidden, and the reply budget leaves room for the answer.
- **A model library**: a checked catalog, Hugging Face search, resumable
  downloads verified by SHA-256, import, and a check of a file's header
  before you download it.
- **CPU, GPU or DSP** per model, with a Measure button that times all
  three on your phone.
- **Built for a phone**: a long reply keeps going when you leave the app
  or turn the screen off (a foreground service with a Stop action), and
  the model is unloaded after 10 minutes in the background or when
  Android runs low on memory.

## How fast

Measured on an iQOO 13 (Snapdragon 8 Elite) with Qwen2.5 0.5B Q4_0,
against llama.cpp `d00685831` on the same phone. Both engines got the same
file and the same six cores. The phone was cooled below 40 °C before each
run, and there were two rounds, run in opposite orders. tok/s, round 1 /
round 2:

| Backend | Engine | Prompt (prefill) | Reply (decode) |
| --- | --- | --- | --- |
| CPU (6 cores) | **Aether** | 973 / 852 | **192 / 194** |
| | llama.cpp | 937 / 843 | 172 / 166 |
| GPU (Adreno 830) | **Aether**, prompt on the CPU | 876 / 804 | **110 / 106** |
| | llama.cpp (OpenCL) | **1387 / 1216** | 58 / 49 |
| DSP / NPU (Hexagon) | **Aether** | **755** | **123** |
| | llama.cpp | 330 / 327 | 75 / 74 |

Aether replies faster on every backend. llama.cpp's GPU processes long
prompts faster. On this phone the CPU is the fastest backend overall, so
it is the app's default. The raw runs and conditions are in the
[journal](https://github.com/seshuthota/Aether/blob/main/results/phase-l3.md)
(step 8); the method is the engine's `docs/benchmarks.md`.

The other catalog models have not been compared with llama.cpp yet.
[`scripts/bench-vs-llama.sh`](scripts/bench-vs-llama.sh) runs that
comparison for every catalog model and backend, and its results will go in
this table and in [`docs/backends.md`](docs/backends.md).

## Models

The catalog ([`catalog.json`](app/src/main/assets/catalog.json)) pins each
file by repository revision, size and SHA-256:

| Model | File | Size | Backends |
| --- | --- | --- | --- |
| Qwen2.5 0.5B Instruct | Q4_0 | 409 MB | CPU, GPU, DSP |
| Qwen2.5 0.5B Instruct | Q4_K_M | 491 MB | CPU, GPU, DSP |
| SmolLM2 360M Instruct | Q8_0 | 386 MB | CPU, GPU, DSP |
| SmolLM2 1.7B Instruct | Q4_K_M | 1.06 GB | CPU, GPU, DSP |
| LFM3 1.7B (reasons by default) | Q4_K_M | 1.10 GB | CPU, GPU, DSP |
| Gemma 4 E2B Instruct | Q4_0 | 2.84 GB | CPU, GPU, DSP |
| Gemma 3 270M Instruct | Q8_0 | 292 MB | CPU, GPU, DSP |
| Gemma 3 1B Instruct | Q8_0 | 1.07 GB | CPU, GPU, DSP |
| Qwen3 0.6B (reasons by default) | Q4_K_M | 397 MB | CPU |
| Qwen3 1.7B (reasons by default) | Q4_K_M | 1.11 GB | CPU |
| Llama 3.2 1B Instruct | Q4_K_M | 808 MB | CPU, GPU, DSP |
| Bonsai 1.7B (1-bit) | Q1_0 | 248 MB | CPU |

Other GGUF files from Hugging Face or your storage work when the engine
supports their architecture and chat template. The app labels each file
**supported**, **experimental** or **unsupported** before you download it.
Base models (files without a chat template) are flagged: they continue
text rather than answer.

## Build

You need JDK 21, Android SDK platform 36, and an arm64 phone running
Android 12 or later.

```
./gradlew assembleDebug        # or installDebug with the phone connected
```

The engine comes as a pinned Android library in `engine/maven`. Its
commit, features and SHA-256 are in [`engine/ENGINE.md`](engine/ENGINE.md),
so the app builds without access to the engine's source.

**Against a local engine checkout** (engine development):

```
# local.properties
aether.local=../aether-infer
```

Kotlin changes in the engine then show up on the next build. Native changes
need `scripts/engine-local.sh`, which rebuilds the engine's native
libraries and installs the app.

**Pinning a new engine:** `scripts/pin-engine.sh <commit> "vulkan hexagon"`
builds the engine at that commit in a temporary worktree and updates
`engine/` and `aether.version`. Without the Hexagon SDK, pass `vulkan`; the
DSP is then greyed out in the app.

**Release signing:** put `storeFile`, `storePassword`, `keyAlias` and
`keyPassword` in a `keystore.properties` file, which is never committed.
`./gradlew assembleRelease` then signs with that key; without the file it
uses the debug key. Release builds have R8 and resource shrinking on.

**Web search:** put `tavily.apiKey=tvly-…` in `local.properties`. The build
turns it into `BuildConfig.TAVILY_API_KEY`, so the key is inside the APK:
do not share a build made with one. Without a key, search uses public
SearXNG instances.

## Test

```
./gradlew test                 # on the PC
scripts/phone-test.sh          # on a connected phone
```

**On the PC** (about 50 JVM tests): the GGUF header reader is checked
against `gguf-py`'s `gguf_dump`, and the Hugging Face client against
recorded responses. The downloader is tested over a mock server: resume, a
server that ignores `Range`, a hash mismatch, a full disk and cancel. Also
covered: the context planner, family sampling, Markdown, stats formatting
and the catalog.

**On the phone:**
- The engine wiring: load, stream, stop, two turns in a row, and the
  fallback when Android refuses the requested CPU cores.
- Every family's chat template: no template markers leak into replies,
  each model names itself correctly, it remembers across turns, and LFM3
  and Gemma 4 keep their reasoning hidden.
- The background reply service.
- The Room migrations.

`phone-test.sh` copies the test models it finds on the PC to the phone and
keeps the screen on while it runs. The checks done by hand are in
[`docs/manual-checks.md`](docs/manual-checks.md).

**Benchmarks:**

```
scripts/bench-vs-llama.sh results/$(date +%F)            # every catalog model
scripts/bench-vs-llama.sh results/qwen qwen2.5-0.5b-instruct-q4_0
```

The script builds the pinned engine's CLI and an unmodified llama.cpp
([`scripts/build-llama-cpp.sh`](scripts/build-llama-cpp.sh), with
llama.cpp's own Snapdragon build preset), then runs both on the phone by
the engine's method. The output is one table per backend, in
`summary.md`.

## Layout

```
app/src/main/java/dev/aether/chatapp/
  AppContainer.kt          process-wide engine, database, HTTP; the Application
  core/engine/             EngineHost (the one engine thread), ReplyService
  core/chat/               messages, context planner, family sampling, stats
  core/models/gguf/        GGUF header reader, remote header check
  core/models/hf/          Hugging Face API
  core/models/download/    resumable downloader and its WorkManager worker
  core/models/catalog/     the bundled catalog
  core/data/               Room database, token store, repositories
  ui/                      Chats, Chat, Library, settings, Markdown
app/schemas/               exported Room schemas
docs/                      backend measurements, manual checks, KV reuse notes
engine/                    the pinned engine library and ENGINE.md
scripts/                   pinning, phone tests, benchmarks
PLAN.md                    the plan, milestones and decisions
```

The Gradle, AGP and Kotlin versions in `gradle.properties` move together
with the engine's Android build.
