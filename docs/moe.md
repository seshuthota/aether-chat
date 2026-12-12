# MiniCPM5-15B-A2.5B in the app: the first mixture-of-experts model

Written 2026-12-11 on `engine-minicpm5` (engine pinned at 4b0b2d1). The
engine side is `../aether-infer/plans/minicpm5-moe.md`; its phone results
are in `../Aether/results/minicpm5/`.

## What is different about this model

Every model in the app so far is one `.gguf` the engine maps whole. This
one is 9.1 GB (Q4_K_M) against about 6 GB of free memory on the iQOO 13, so
`Aether.open` on it maps more than the phone has. It is a mixture of
experts: each layer has 160 experts and a token uses 16, so a token touches
about 2.5B of the 15B weights. The engine keeps the rest of the model
(~1 GB: attention, router, shared experts, embeddings) mapped, and reads
experts from flash into a cache of a fixed size, which is what makes it
run.

A MiniCPM5 model in the app is three files, not one:

| File | Size | From | Role |
| --- | --- | --- | --- |
| `MiniCPM5-15B-A2.5B-Q4_K_M.gguf` | 9,115,883,936 | `openbmb/MiniCPM5-15B-A2.5B-GGUF` | the model |
| `MiniCPM5-15B-A2_5B-expert_prefetch_predictor.safetensors` | 35,395,232 | `openbmb/MiniCPM5-15B-A2.5B-Q4_K_M-LCO-GGUF` | the trained predictor: which experts the next layer will want, so the cache reads them ahead |
| the expert pack (`.experts`) | 8,206,422,016 | written on the phone by `Aether.packExperts` | the same expert bytes laid out one read per expert |

Both repos are Apache-2.0 and not gated. The predictor on the phone
(`/data/local/tmp/aether/`) has the Hugging Face file's sha256
(`fb16788d…`), and the phone's model is the GGUF repo's Q4_K_M byte count.
The LCO repo's own GGUF (9,186,770,944 bytes) is a different file; the
engine was measured with the plain Q4_K_M plus the LCO predictor.

Engine numbers on the iQOO 13 (cores 2-7, from the pack, with the
predictor): decode about 12-13 tok/s with a 2 GB cache, 16-17 with 3 GB;
prompt about 60 tok/s. Without the predictor: about 10 % more flash reads
and about 5-9 % slower. Without the pack: about 20 % slower. Same output
in every case: the cache, the pack and the predictor change speed, never
the tokens.

## Decisions (defaults in bold, used until decided)

1. **The predictor is required.** A MiniCPM5 model without its predictor
   shows "needs its predictor" and does not load. (Seshu, 2026-12-11: "the
   predictor is important and we need to have that".) A debug-build
   switch can load without it, to measure the difference.
2. **The pack is built automatically** once the model is in the library,
   in the background with a notification, after a free-space check
   (8.2 GB + 10 %). Until it is built the model can still load from its own
   file (slower), and says so.
3. **The expert cache: the largest of 3500, 3000 or 2000 MB that leaves
   about 3.5 GB of the phone's memory free** (decided 2026-12-12; decided at
   load from `MemoryInfo.availMem`; a setting per model overrides it). X0:
   app memory is the cache plus about 1 GB; 3500 MB gave 17.2 tok/s at
   4.5 GB PSS, 3000 MB 16.3, 2000 MB 11.6. Below about 1 GB of cache the
   engine is not worth running: refuse with a message.
4. **CPU only.** GPU decode with the cache is the engine's M3, not done. The
   GPU and DSP chips do not show for this model.
5. **Context 4096 by default** (KV at f32: 56 KiB a token, 224 MiB at
   4096); 8192 allowed in the settings when memory allows.

## Steps, each with its own check

### X0. Learn on the phone first (gate)

The engine measured all this from `adb shell` and its own sample app. The
app is a different process: Android's limits for an app, the low-memory
killer, vivo's freezer, the chat's own memory. Before building screens:

- An instrumented test, `MoeDeviceTest`, run through `scripts/phone-test.sh`
  (never gradle's connected tests), reading the three files from
  `/data/local/tmp/aether/` (SKIPs if absent, like the Talk tests):
  - `openExperts` with pack and predictor at 2000 and 3000 MB: load time,
    PSS before and after, a 256-token reply's decode tok/s, the cache's
    hit rate and MB read a token, and the reply text.
  - The same without the predictor and without the pack: the numbers the
    decisions above lean on, measured from inside the app.
  - What `Aether.open` (all mapped) does to the app on this phone: whether
    it is killed, and how fast it is if not. That decides whether a plain
    load must be refused for MoE models, or only warned about.
- **Check:** pack + predictor at 2000 MB gives about the engine's numbers
  (within 10 %) and the app is not killed during a 5-minute chat with
  another app opened in between. Results go into this file.
- **Gate:** if the app is killed or far slower than the engine's numbers,
  stop and find out why before building on it.

### X0 results (2026-12-12, iQOO 13, on battery, engine 4b0b2d1)

`MoeDeviceTest`, inside the app's process: the model with `openExperts`,
cores 2-7, context 2048, a 65-token prompt, 256 greedy tokens, thinking
off. **Every setup gave the same reply, word for word**, and the app was
never killed (the most memory it used was 4.5 GB, with 3.9 GB still free on the phone).

| Setup | Decode tok/s | Expert hits | Flash read a token | App PSS | Engine's number |
| --- | --- | --- | --- | --- | --- |
| pack + predictor, 2000 MB | 11.5-11.6 | 89.9 % | 232 MB | 3.1 GB | ~12.3 |
| pack + predictor, 3000 MB | 15.6-16.3 | 92.6 % | 137 MB | 4.0 GB | ~16-17 |
| pack + predictor, 3500 MB | 17.2-17.8 | 93.6 % | 104 MB | 4.5 GB | - |
| pack, no predictor, 2000 MB | 10.6 | 82.8 % | 238 MB | 3.0 GB | - |
| predictor, no pack, 2000 MB (cool start) | 9.5 | 89.8 % | 239 MB | 3.1 GB | ~10 |

- **Within the engine's numbers**: the gate holds.
- The predictor: +7 points of hits, about +10 % decode. The pack: +22 %.
- Memory: PSS is the cache plus about 1 GB (the resident core and a 2048
  KV cache; the app itself ~0.1-0.25 GB). Load takes 0.6-1.1 s; the cache
  fills during the first reply.
- Every MB of cache counts: 3000 -> 3500 is -24 % flash reads and +5.5 %
  decode, measured with 3500 second (starting hotter).
- **Heat:** 41 -> 69 C in two runs of about a minute each. Runs compared
  need the same start temperature; an order with heat against the winner.
  A long chat will throttle: X6 measures tok/s after 5-10 minutes.
- **Screen off kills it:** on battery `svc power stayon` does nothing; the
  screen timed out, the phone entered Doze and decode fell to 0.55 tok/s.
  The test keeps the screen on (`FLAG_KEEP_SCREEN_ON`). The app has to
  decide what a MoE reply does with the screen off (X3).
- Prompt speed (19-27 tok/s here) is a cold cache on a short prompt, not
  comparable with the engine's 60 at 512; X6 measures long prompts.

### X1. Knowing the model

- `GgufReader`: the `minicpm5_moe` architecture is family "MiniCPM5",
  SUPPORTED (the engine reads its chat template, `ChatTemplate::MiniCpm5`),
  CPU only, hybrid thinking (the chat's thinking switch applies).
- `GgufInfo` says whether a file has routed experts (tensors named
  `ffn_*_exps`) and their bytes, so the app knows from the file, not the
  name, that a model needs the expert path.
- **Check:** unit tests against a header captured from the real file.
- **Done 2026-12-12.** `app/src/test/resources/gguf/minicpm5-15b-a2.5b-q4_k_m.*`
  is the real header with the vocabulary emptied (6 KB); `MiniCpm5GgufTest`
  checks family, support, CPU only, 160/16 experts, and expert bytes
  8,206,417,920 (the pack's size less its 4 KB header). Sampling from the
  file's `general.sampling.*` keys: temperature 1.0, top-p 0.95, thinks by
  default. Until X3, `EngineHost` refuses a file with routed experts
  (`MoeNotReadyException`) rather than open all 9 GB on the dense path.

### X2. The companion files

- On disk, next to the model in `filesDir/models/`:
  `<name>.gguf`, `<name>.experts` (pack), `<name>.predictor.safetensors`.
  `ModelScanner` still lists only `.gguf`; `LocalModel` gains the paths of
  its pack and predictor when they exist.
- The predictor is imported with the system picker or downloaded (X5). It is
  identified by content: a safetensors header whose tensors match
  MiniCPM5's predictor, and the known sha256 (another one is allowed with a
  warning, as Talk does; the engine itself refuses a predictor of another
  model at load).
- The pack is written by `Aether.packExperts` in a foreground worker (the
  download worker's pattern: a notification with progress, survives the
  app going to the background, a `.part` renamed when done). A pack of
  another file is refused by the engine at load; the app then deletes and
  rebuilds it.
- Deleting the model deletes all three.
- **Check:** unit tests for naming, identification and deletion; on the
  phone, build a pack from the app and compare its size with the one in
  `/data/local/tmp/aether/`.
- **Done 2026-12-12.** `core/models/moe/` (`ExpertPaths`, `PredictorFile`,
  `buildExpertPack`, `ExpertPackWorker`) and `ExpertRepository`. As built:
  the companions are found from the model's path (`ExpertPaths`), not kept
  in `LocalModel`; the engine's own `.partial` is the part file and gives
  the progress; the engine's write cannot be interrupted, so a model
  deleted meanwhile has its pack removed when the write ends. The library's
  Import takes a predictor too, by content, and puts it next to every model
  it fits. A pack's state is its size only; a pack of another file is the
  engine's refusal at load, and deleting and rebuilding it is X3's.
- Measured on the iQOO 13 (`ExpertFilesDeviceTest`): the worker built the
  pack in 14.5 s, byte for byte the engine tool's; the predictor was known
  as the tested file; deleting the model, also in the middle of a build,
  left nothing. MiniCPM5's header parses in 40 ms (988 ms before
  `FileSource` read through a window; the X1 guard parses one at every
  load).

### X3. Loading it properly

- `EngineHost.openInfo`: a model with experts opens with
  `Aether.openExperts(path, cores, maxSeq, cacheMb, pack, kvCache,
  predictor)`; everything after (chat, stop, tools, stats) is the same
  session API.
- The cache size from decision 3; the memory check before the load counts
  the cache plus the ~1 GB core plus the KV cache.
- The library row: "MiniCPM5 · experts from flash · cache 2 GB", the
  predictor's and the pack's state, and why it cannot load if it cannot.
- **Check:** `EngineHostTest`-style device test: load, chat, unload, load
  again; a missing predictor refuses with the message; Talk's reservation
  unloads it like any model.

- **Done 2026-12-12** (d0d4186; `ExpertCache`, `EngineHost.openExperts`,
  `MoeChatDeviceTest` on the pinned engine). The cache and the KV cache
  count against free memory, not the ~1 GB core: it is mapped from the file
  and Android can drop it. Where no size leaves 3.5 GB free the cache
  shrinks to what leaves 2 GB, down to 1 GB, then refuses. A refused pack is
  deleted and rebuilt while the chat reads the model file; the next turn
  after that uses the pack. The screen stays on during a reply.

### X4. Seeing what the cache does

- `expertCacheStats()` after each reply into the chat's stats panel: hit
  rate, MB read a token, time waiting for flash. These are what we learn
  from: whether a cache size or a prompt shape helps.
- One summary log line a reply (like Talk's), for comparing runs.
- **Check:** the numbers move as expected between 2000 and 3000 MB.

- **Done 2026-12-12** (d0d4186): stats panel, reply details (Room 5) and a
  log line a reply (tag `AetherMoe`). The 2000 against 3000 MB comparison
  was X0's; it has not been repeated through the panel's numbers.

### X5. The catalog

- One catalog entry with two files (model and predictor), each pinned to
  its repo's revision, size and sha256 (the values in the table above), and
  the pack built after. `CatalogModel` gains a list of companion files;
  the downloader takes them in order.
- Free-space check for all of it: 9.1 + 0.04 + 8.2 GB, plus 10 %.
- **Check:** a full download on the phone over Wi-Fi, then the pack, then
  a chat.

- **Built 2026-12-12** (d0d4186). On the phone: both pinned URLs answer,
  the predictor downloads and verifies. **Open:** the full 9.1 GB download,
  by hand (`docs/manual-checks.md`).

### X6. On the phone by hand

- `docs/manual-checks.md` gets a MiniCPM5 section: import or download,
  pack progress, first load, a chat with thinking on and off, a long
  prompt (prompt speed is the weak spot: a 512-token chunk touches nearly
  every expert), the stats panel, delete.
- Measurements into this file: load time, tok/s, hit rate and PSS at each
  cache size, in the app.

- **First long chat, 2026-12-12** (`measuresALongChat`, pinned engine,
  automatic cache, context 4096). Not a clean run: battery saver was on at
  the start and off at the end, the phone was put on charge on the way, and
  the skin sensors ended at 48-51 °C (Android's thermal status 4).

  | Turn | New prompt | Decode | From memory | Read/token | Waited |
  | --- | --- | --- | --- | --- | --- |
  | thinking, 400 tokens | 25 in 2.5 s | 13.0 tok/s | 93.6 % | 165 MB | 9.3 s |
  | long prompt | 1344 in 31 s (43 tok/s) | (a few tokens) | 4.2 % | 30 MB | 1.8 s |
  | essay 1, 600 tokens | 19 in 1.3 s | 3.2 tok/s | 96.0 % | 105 MB | 27.8 s |
  | essay 2 | 24 in 11.2 s | 2.6 tok/s | 96.1 % | 104 MB | 30.8 s |
  | essay 3 | 24 in 5.1 s | 2.7 tok/s | 95.8 % | 115 MB | 22.8 s |
  | essay 4 | 24 in 10.9 s | 2.6 tok/s | 95.8 % | 115 MB | 8.3 s |

  No crash or kill in 16 minutes; PSS steady at 4.7 GB, 4.2-4.4 GB
  available. **Do not use these speeds:** a stuck process of another project
  (`tr`, from `/data/local/tmp/procs.sh`) was keeping a core busy all
  through it, found afterwards. What each of that, battery saver and the hot
  start cost is not known.
- **Clean runs, 2026-12-12** (same test, pinned engine, battery saver off,
  on battery, nothing else busy, both started at 37.0-37.4 °C skin). The
  automatic cache differed, as free memory did: 2000 MB, then 3000 MB.

  | Turn | Cores 2-7, 2000 MB | Cores 6-7, 3000 MB |
  | --- | --- | --- |
  | thinking, 400 tokens | 9.5 tok/s, waited 24.3 s | 10.8 tok/s, waited 9.8 s |
  | prompt, 1344 tokens | 47.5 tok/s | 30.3 tok/s |
  | essay 1, 600 tokens | 12.0 tok/s, 92.4 %, waited 19.5 s | 10.2 tok/s, 95.1 %, 6.3 s |
  | essay 2 | 11.0 tok/s, 92.4 %, 16.7 s | 8.1 tok/s, 95.1 %, 4.6 s |
  | essay 3 | 9.8 tok/s, 92.1 %, 16.3 s | 7.0 tok/s, 94.7 %, 3.7 s |
  | essay 4 | 7.7 tok/s, 92.0 %, 17.6 s | 6.4 tok/s, 94.7 %, 4.2 s |
  | caps at the end (cpu2/cpu6) | 960/1209 MHz | 1363/1401 MHz |
  | whole test | 329 s | 408 s |

  Cores 2-7 stay the app's choice: faster in every essay and on the prompt,
  even with the smaller cache. Both reach thermal status 4 (about 50 °C
  skin) within minutes, and speed was still falling when the test ended, so
  the level it settles at is not known. Cool, the caps were already
  2400/2438 of 3532/4320 MHz. The cache matters too: at 2000 MB the waits
  are 23-39 % of an essay's decode time.
- **R8 release build on the phone, 2026-12-12:** installs over the debug
  build with models and chats kept; load, chat, follow-up, Markdown, library
  rows and a restart work. Import, search, download, rename and delete were
  not tried in it. With the automatic 3500 MB cache: 13.4 tok/s over 1535
  tokens, 15.6 over 862 (not from a controlled temperature).
- **Thinking starts off, longest reply 1024** (other families: the
  template's default, 512). "Compare Canberra with Sydney in a table then
  explain the history in detail" with thinking on spent 1536 tokens, and
  with more room 3072 (5 minutes), without an answer; off, it answered in
  full in 862 tokens, one minute. Two short puzzles with thinking on were
  right in 164 and 319 tokens. Settings already saved for a model do not
  change. The engine has no limit on reasoning alone; one that ends it and
  starts the answer would be the real fix.
- **Thinking is shown as it is written** (`ThinkingSplitter`,
  `ReplyProgress.kt`; Room 6). The engine's `hideThink` is off for chats and
  the app parts the reasoning from the answer: LFM3 and MiniCPM5 open the
  span in the prompt, so their replies start inside it. It is stored beside
  the message and never sent back to the model.
- **Open:** cores 2-7 with a 3000 or 3500 MB cache from a cool start, a
  longer run to see where the speed settles, and the hand checks.

## Not in this plan

GPU decode with the expert cache (engine M3), the opt-in expert skip
(`AETHER_EXPERT_SKIP`, changes the output), the xq4k variant (a separate
file, not shipped), other MoE models. Each comes after X0-X6 hold.
