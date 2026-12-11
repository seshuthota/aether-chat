# Pinned engine

- Engine commit: `4b0b2d1e852377480be3e4387aae2d91ab011cac`
- Version: `0.1.0-4b0b2d1`
- Features: `vulkan hexagon`
- AAR: `engine/maven/dev/aether/aether/0.1.0-4b0b2d1/aether-0.1.0-4b0b2d1.aar`
- SHA-256: `2a7b2bfb5565f0d1a18c30c659741e864c03d83bfcf828a4a909d0ebda15b11c`
- Built: 2026-12-11 by Seshu Thota

The app depends on `dev.aether:aether:0.1.0-4b0b2d1` by default
(`gradle.properties`). A local checkout overrides it with
`aether.local=../aether-infer` in `local.properties` (PLAN.md 4.1).

DSP is available only when the features include `hexagon`. The app reads
the engine's error at DSP load and greys the backend out if this AAR lacks
it (PLAN.md 8).
