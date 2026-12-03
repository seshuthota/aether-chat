# Pinned engine

- Engine commit: `f8ec824b96100c9b6ef2fb6fbda1ee7087866ad0`
- Version: `0.1.0-f8ec824`
- Features: `vulkan hexagon`
- AAR: `engine/maven/dev/aether/aether/0.1.0-f8ec824/aether-0.1.0-f8ec824.aar`
- SHA-256: `9a34e2ea4b5ec2e480e76dbb6f6d41a70334a9d3d6052d649bb13d113a1ac5d2`
- Built: 2026-11-25 by Seshu Thota

The app depends on `dev.aether:aether:0.1.0-f8ec824` by default
(`gradle.properties`). A local checkout overrides it with
`aether.local=../aether-infer` in `local.properties` (PLAN.md 4.1).

DSP is available only when the features include `hexagon`. The app reads
the engine's error at DSP load and greys the backend out if this AAR lacks
it (PLAN.md 8).
