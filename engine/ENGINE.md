# Pinned engine

- Engine commit: `0491ca81c03ebc820ee33ad6c82ca9e827fa4201`
- Version: `0.1.0-0491ca8`
- Features: `vulkan hexagon`
- AAR: `engine/maven/dev/aether/aether/0.1.0-0491ca8/aether-0.1.0-0491ca8.aar`
- SHA-256: `395ede1d0089c681203479bcb66f594c3f3c7af6011ae63c89f6424bbeb74204`
- Built: 2026-11-08 by Seshu Thota

The app depends on `dev.aether:aether:0.1.0-0491ca8` by default
(`gradle.properties`). A local checkout overrides it with
`aether.local=../aether-infer` in `local.properties` (PLAN.md 4.1).

DSP is available only when the features include `hexagon`. The app reads
the engine's error at DSP load and greys the backend out if this AAR lacks
it (PLAN.md 8).
