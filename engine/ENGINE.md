# Pinned engine

- Engine commit: `3d92d0807aafe499306fd103a9ad12c194156b85`
- Version: `0.1.0-3d92d08`
- Features: `vulkan hexagon`
- AAR: `engine/maven/dev/aether/aether/0.1.0-3d92d08/aether-0.1.0-3d92d08.aar`
- SHA-256: `22b572c684ac6793c346e068f9a590aeb99180e2bef112d1161114c57d20ee7a`
- Built: 2026-11-07 by Seshu Thota

The app depends on `dev.aether:aether:0.1.0-3d92d08` by default
(`gradle.properties`). A local checkout overrides it with
`aether.local=../aether-infer` in `local.properties` (PLAN.md 4.1).

DSP is available only when the features include `hexagon`. The app reads
the engine's error at DSP load and greys the backend out if this AAR lacks
it (PLAN.md 8).
