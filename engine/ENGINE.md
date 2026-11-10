# Pinned engine

- Engine commit: `f6aea507721b85537e99b177fe5c20bdafe5e18a`
- Version: `0.1.0-f6aea50`
- Features: `vulkan hexagon`
- AAR: `engine/maven/dev/aether/aether/0.1.0-f6aea50/aether-0.1.0-f6aea50.aar`
- SHA-256: `505f2fb9e4a76bd3a67787e591ce6990fa88ad131450023a5da70df1b5a7dad6`
- Built: 2026-11-10 by Seshu Thota

The app depends on `dev.aether:aether:0.1.0-f6aea50` by default
(`gradle.properties`). A local checkout overrides it with
`aether.local=../aether-infer` in `local.properties` (PLAN.md 4.1).

DSP is available only when the features include `hexagon`. The app reads
the engine's error at DSP load and greys the backend out if this AAR lacks
it (PLAN.md 8).
