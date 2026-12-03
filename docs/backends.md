# Backends and the app's measurements

The engine's backend contract is in `aether-infer/docs/backends.md`; this
file records what the app measured on the iQOO 13, with the app's own
`EngineHost` (internal storage, `maxSeq` 4096 unless noted).

## App runs

| model | backend | load | prefill | decode | where |
| --- | --- | --- | --- | --- | --- |
| SmolLM2 135M Q4_0 | CPU 2-7 | 139–248 ms | 1552 tok/s | 248–375 tok/s | M1/M0 sample screen, ctx 2048–4096 |
| SmolLM2 135M Q4_0 | GPU | 1149 ms | 1243 tok in 833 ms (1492 tok/s) | 128.4 tok/s | M1, ctx 4096, GPU + CPU prompt |
| SmolLM2 135M Q8_0 | DSP | 148 ms | 1771 tok in 2087 ms (849 tok/s) | 188.7 tok/s | M1, ctx 4096 |
| Qwen2.5 0.5B Q4_0 | CPU 2-7 | 439–455 ms | 59 decode tok | 141–148 tok/s | Measure, ctx 4096, downloaded |
| Qwen2.5 0.5B Q4_0 | GPU | 2044 ms | 44 decode tok | 88.3 tok/s | Measure, GPU + CPU prompt |
| Qwen2.5 0.5B Q4_0 | DSP | 296 ms | 47 decode tok | 93.5 tok/s | Measure |
| LFM3 1.7B Q4_K_M | CPU | — | — | — | chats correctly (ChatTemplateDeviceTest, 2026-11-09); not measured |
| SmolLM2 360M Q8_0 | CPU | — | — | — | chats correctly (ChatTemplateDeviceTest, 2026-11-09); not measured |
| Gemma 4 E2B Q4_0 | CPU | — | — | — | chats correctly (ChatTemplateDeviceTest, 2026-11-09); not measured |

The speeds are from a single warm run, not a cooled benchmark; the phone
was at 38–46 °C. Use the "Measure" button in Chat settings for a consistent
CPU/GPU/DSP run on one model; it loads each backend, generates 32 greedy
tokens and reports load, prefill and decode.

## Against llama.cpp

`scripts/bench-vs-llama.sh OUT [catalog-id ...]` measures the catalog
models with the pinned engine's CLI and an unmodified llama.cpp
(`scripts/build-llama-cpp.sh`: llama.cpp's own Snapdragon preset, CPU +
OpenCL + Hexagon v79), each backend through the engine's
`bench/compare.sh`: the same file, cores 2-7, the screen held on, cooled
below 40 °C, two rounds in opposite order, median and min-max. Its
`summary.md` goes here and into the README's table.

So far only Qwen2.5 0.5B Q4_0 has been compared (the engine's run against
llama.cpp `d00685831`, in the README). The rest is pending a phone session.

## Defaults

- The default backend stays **CPU** (the plan's decision 4): it loads every
  model and was the fastest on Qwen2.5 0.5B Q4_0 (141–148 tok/s vs 88 GPU
  and 93 DSP). Pick per family from Measure runs once the whole catalog
  has been measured.
- CPU cores default `2-7` (the engine's tuned set on the Snapdragon 8
  Elite); the setting is per model.
- GPU with a CPU copy for the prompt (`cores` non-empty) doubles memory;
  Gemma 4 and LFM3 have no CPU prompt and run it on the GPU (the engine
  falls back, `aether_prompt_on_cpu` is 0).
- DSP needs the `hexagon` AAR. The pinned AAR has it. The phone loaded
  Q5_0 and Q8_0 files on the DSP even though the engine docs describe
  `--pure` Q4_0 / Q4_K_M; the header chips are permissive and the actual
  load result is what the library records.
- In the newer families, Gemma 3 and Llama 3.2 run on the CPU, GPU and
  DSP; Qwen3 is CPU-only (its per-head q/k norms need a path the device
  backends do not have yet), and Bonsai's Q1_0 weights are CPU-only too.

## Network note

The test phone's IPv6 route to Hugging Face times out while IPv4 works
(14 ms). The app's HTTP clients prefer IPv4 (sorted DNS), which made
downloads and search start immediately. On IPv6-only networks the same
list still contains IPv6 addresses.
