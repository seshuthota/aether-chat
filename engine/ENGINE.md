# Pinned engine

- Engine commit: `5953f5b3962c56fbb9b64b0afdc1baa9f3f22e91`
- Version: `0.1.0-5953f5b`
- Features: `vulkan hexagon`
- AAR: `engine/maven/dev/aether/aether/0.1.0-5953f5b/aether-0.1.0-5953f5b.aar`
- SHA-256: `5225e051f02e7c612c5f295f3141a6acf66d0c9216211c3330e1bd281fe374b7`
- Built: 2026-12-03 by Seshu Thota

The app depends on `dev.aether:aether:0.1.0-5953f5b` by default
(`gradle.properties`). A local checkout overrides it with
`aether.local=../aether-infer` in `local.properties` (PLAN.md 4.1).

DSP is available only when the features include `hexagon`. The app reads
the engine's error at DSP load and greys the backend out if this AAR lacks
it (PLAN.md 8).
