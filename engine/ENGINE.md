# Pinned engine

- Engine commit: `9453e34f2a8fd94537f0523d8d64597513981808`
- Version: `0.1.0-9453e34`
- Features: `vulkan hexagon`
- AAR: `engine/maven/dev/aether/aether/0.1.0-9453e34/aether-0.1.0-9453e34.aar`
- SHA-256: `38777528b0cba1ce30f3ba1099bccdc54b3a5e28e2508c696842cd018d844ee8`
- Built: 2026-12-11 by Seshu Thota

The app depends on `dev.aether:aether:0.1.0-9453e34` by default
(`gradle.properties`). A local checkout overrides it with
`aether.local=../aether-infer` in `local.properties` (PLAN.md 4.1).

DSP is available only when the features include `hexagon`. The app reads
the engine's error at DSP load and greys the backend out if this AAR lacks
it (PLAN.md 8).
