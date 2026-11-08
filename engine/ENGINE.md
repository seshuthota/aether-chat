# Pinned engine

- Engine commit: `56ae5f8ead71bd9c2add4652b76f659df275bc4e`
- Version: `0.1.0-56ae5f8`
- Features: `vulkan hexagon`
- AAR: `engine/maven/dev/aether/aether/0.1.0-56ae5f8/aether-0.1.0-56ae5f8.aar`
- SHA-256: `c90023b33abcf8f7f811724a47e0bc3da1678f688a73e54861f11323d50a5eaa`
- Built: 2026-11-08 by Seshu Thota

The app depends on `dev.aether:aether:0.1.0-56ae5f8` by default
(`gradle.properties`). A local checkout overrides it with
`aether.local=../aether-infer` in `local.properties` (PLAN.md 4.1).

DSP is available only when the features include `hexagon`. The app reads
the engine's error at DSP load and greys the backend out if this AAR lacks
it (PLAN.md 8).
