# Aether Chat

An Android app for chatting with small language models entirely on your
phone. Pick a model from the catalog (or any compatible GGUF file), and the
app runs it on the phone's CPU, GPU or Hexagon DSP through the
[Aether engine](https://github.com/seshuthota/aether-infer), an LLM
inference engine written from scratch in Rust for phones. Nothing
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
- **Talk**: a spoken, full-duplex conversation with a research voice
  model (LFM3 Duplex): it listens while it speaks, murmurs while you talk,
  and keeps a history of past talks. You import its files yourself; see
  [Talk](#talk).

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
| MiniCPM5 15B A2.5B (mixture of experts, reasons by default) | Q4_K_M | 9.12 GB + 8.21 GB expert pack | CPU |

MiniCPM5 is larger than a phone's free memory. Each token uses 16 of a
layer's 160 experts, so the app keeps a cache of them (2 to 3.5 GB, by what
the phone has free) and reads the rest from storage. A small trained
predictor, downloaded with the model, chooses what to read ahead, and the
app rearranges the experts once into a pack that reads faster. See
[`docs/moe.md`](docs/moe.md).

Other GGUF files from Hugging Face or your storage work when the engine
supports their architecture and chat template. The app labels each file
**supported**, **experimental** or **unsupported** before you download it.
Base models (files without a chat template) are flagged: they continue
text rather than answer.

## Talk

Talk (in the drawer) is a spoken conversation with
`MAdel121/LFM3-Audio-2B-Full-Duplex`. Both sides can speak at once: the
model hears you while it answers, murmurs ("mm-hm") while you talk at
length, and decides by itself when to take or give up the turn. The screen
shows live captions, a level ring, and the time a talk has left before it
fills its context (about 2.5 minutes at the default 4096 positions; 8192
is an option in Talk settings).

**License.** The model, its audio files and its ear head are a
**non-commercial research release**. The app does not ship them, download
them or link to them, and they are not in this repository. Talk asks you
to accept the license before you import anything, and the screen says
"research model, non-commercial" while it runs.

**The files.** You convert four files from the model's repository with the
engine's tools (`tools/merge_lfm3_duplex.py`, `aether quantize`,
`tools/make_lfm3_duplex_sidecar.py`), then pick all four at once in
Talk → Import files. The app identifies each file by its content, not its
name:

| Role | The tested build |
| --- | --- |
| Language model | `LFM3-Duplex-2B-Q4_0.gguf`, 982 MB |
| Audio mmproj (ear, depth decoder, codec) | `mmproj-LFM3-Duplex-Q8_0.gguf`, 304 MB |
| Sidecar | `duplex.json`, 26 KB |
| Ear head | `earhead.safetensors`, 1.4 MB |

Files that match the engine's measured build by SHA-256 show as "the
tested build". Other conversions are allowed with a warning. A Q4_K
language model runs at about half real time on the phone and an
unquantized mmproj falls behind after about 2000 positions, so both warn
loudly.

**Headphones sound best.** Wired or USB-C headphones are used when they
are plugged in. Without them a talk runs on the phone's speaker and
microphone in communication mode, where the phone's echo canceller keeps
the model from hearing itself. Bluetooth is not supported yet (its latency
and call-quality microphone are unmeasured), so with only Bluetooth
headphones the talk uses the speaker. Unplugging the headphones a talk
began on, a call, or another app taking the audio ends the talk.

**One model at a time.** A talk needs about 1.4 GB. Starting one unloads
the chat's model (it loads again on your next message), and Talk refuses
to start with less than 2 GB of free memory. A talk keeps running with
the app in the background or the screen off (a foreground service with a
Stop action) and keeps the screen on while the app is open.

**History and recording.** Every finished talk is kept under History with
its turns. "Keep the audio" (off by default) also saves each talk as a
stereo 24 kHz WAV, you on the left and the model on the right, which you
can share or delete.

## Build

You need JDK 21, Android SDK platform 36, and an arm64 phone running
Android 12 or later.

```
./gradlew assembleDebug        # or installDebug with the phone connected
```

The engine comes as a pinned Android library in `engine/maven`. Its
commit, features and SHA-256 are in [`engine/ENGINE.md`](engine/ENGINE.md),
so the app builds without the engine's source. To build against the
engine itself, clone [aether-infer](https://github.com/seshuthota/aether-infer) beside this repository.

**Against a local engine checkout** (engine development):

```
# local.properties
aether.local=../aether-infer
```

Kotlin changes in the engine then show up on the next build. Native changes
need `scripts/engine-local.sh`, which rebuilds the engine's native
libraries and installs the app. `AETHER_PINNED=1` builds or tests with the
pinned engine anyway.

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
and the catalog. For Talk: identifying the files (synthetic headers made in
code; nothing from the licensed files), the talk state machine and turn
assembly, the headphone rules, the recording's WAV layout, the history,
and screenshots of every Talk state (`app/build/screenshots/talk-*.png`).

**On the phone:**
- The engine wiring: load, stream, stop, two turns in a row, and the
  fallback when Android refuses the requested CPU cores.
- Every family's chat template: no template markers leak into replies,
  each model names itself correctly, it remembers across turns, and LFM3
  and Gemma 4 keep their reasoning hidden.
- The background reply service.
- The Room migrations.
- Talk, when the duplex files are on the phone in
  `/data/local/tmp/aether/duplex/` (pushed by the engine's
  `scripts/duplex-phone.sh`, never bundled): a recorded question through
  the app gives the engine CLI's turns, and a live talk under the
  foreground service starts and stops cleanly. Without the files these
  tests are skipped.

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
  core/duplex/             Talk: its files, DuplexHost, TalkService, route, recording, history
  core/chat/               messages, context planner, family sampling, stats
  core/models/gguf/        GGUF header reader, remote header check
  core/models/hf/          Hugging Face API
  core/models/download/    resumable downloader and its WorkManager worker
  core/models/catalog/     the bundled catalog
  core/data/               Room database, token store, repositories
  ui/                      Chats, Chat, Library, Talk, settings, Markdown
app/schemas/               exported Room schemas
docs/                      backend measurements, manual checks, KV reuse notes
engine/                    the pinned engine library and ENGINE.md
scripts/                   pinning, phone tests, benchmarks
PLAN.md                    the plan, milestones and decisions
```

The Gradle, AGP and Kotlin versions in `gradle.properties` move together
with the engine's Android build.
