#!/usr/bin/env bash
# Builds the engine AAR at one commit and pins it in engine/maven, then points
# gradle.properties at it. Writes engine/ENGINE.md with the build facts.
#
#   scripts/pin-engine.sh <engine-commit> [features]
#
# features defaults to "vulkan hexagon" (CPU + GPU + DSP). Use "vulkan" on a
# machine without the Hexagon SDK; DSP then fails at load and the app greys it
# out (PLAN.md 4.2, 8).
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
engine=${AETHER_ENGINE:-$root/../aether-infer}
commit=${1:?usage: scripts/pin-engine.sh <engine-commit> [features]}
features=${2:-vulkan hexagon}

[ -d "$engine/.git" ] || {
    echo "engine checkout not found at $engine (set AETHER_ENGINE)" >&2
    exit 1
}
git -C "$engine" cat-file -e "$commit^{commit}" 2>/dev/null || {
    echo "no commit $commit in $engine" >&2
    exit 1
}

tmp=$(mktemp -d "${TMPDIR:-/tmp}/aether-pin.XXXXXX")
tree=$tmp/engine
cleanup() {
    git -C "$engine" worktree remove --force "$tree" >/dev/null 2>&1 || true
    rm -rf "$tmp"
}
trap cleanup EXIT

echo "==> worktree $tree at $commit"
git -C "$engine" worktree add --detach "$tree" "$commit" >/dev/null

# .cargo/config.toml is gitignored (it names this machine's NDK linker), so
# the worktree needs a copy.
if [ -f "$engine/.cargo/config.toml" ]; then
    mkdir -p "$tree/.cargo"
    cp "$engine/.cargo/config.toml" "$tree/.cargo/config.toml"
fi

# The engine's Android build needs sdk.dir. Reuse the main checkout's, or
# write one from ANDROID_HOME / ANDROID_SDK_ROOT.
if [ -f "$engine/android/local.properties" ]; then
    cp "$engine/android/local.properties" "$tree/android/local.properties"
else
    sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
    [ -n "$sdk" ] || { echo "no android/local.properties and no ANDROID_HOME" >&2; exit 1; }
    printf 'sdk.dir=%s\n' "$sdk" > "$tree/android/local.properties"
fi

echo "==> native libs (features: $features)"
# Pinned commits may predate the engine's own 16 KB link flag; ask lld for
# 16 KB-aligned LOAD segments here too (Android 15+ devices may use them).
export RUSTFLAGS="${RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"
(cd "$tree" && FEATURES="$features" scripts/android-native.sh)

echo "==> :aether:assembleRelease"
(cd "$tree/android" && ./gradlew --no-daemon :aether:assembleRelease)

version=$(sed -n 's/^version = "\([^"]*\)"/\1/p' "$tree/Cargo.toml" | head -1)
[ -n "$version" ] || { echo "cannot read the crate version from Cargo.toml" >&2; exit 1; }
short=$(git -C "$tree" rev-parse --short=7 HEAD)
pinned="$version-$short"
aar="$tree/android/aether/build/outputs/aar/aether-release.aar"
[ -f "$aar" ] || { echo "AAR not found at $aar" >&2; exit 1; }

dest="$root/engine/maven/dev/aether/aether/$pinned"
mkdir -p "$dest"
cp "$aar" "$dest/aether-$pinned.aar"
cat > "$dest/aether-$pinned.pom" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>dev.aether</groupId>
  <artifactId>aether</artifactId>
  <version>$pinned</version>
  <packaging>aar</packaging>
</project>
EOF

sha=$(sha256sum "$dest/aether-$pinned.aar" | cut -d' ' -f1)
full=$(git -C "$tree" rev-parse HEAD)
built=$(date -u +%F)
by=$(git config --global user.name 2>/dev/null || true)
[ -n "$by" ] || by=$(whoami)

cat > "$root/engine/ENGINE.md" <<EOF
# Pinned engine

- Engine commit: \`$full\`
- Version: \`$pinned\`
- Features: \`$features\`
- AAR: \`engine/maven/dev/aether/aether/$pinned/aether-$pinned.aar\`
- SHA-256: \`$sha\`
- Built: $built by $by

The app depends on \`dev.aether:aether:$pinned\` by default
(\`gradle.properties\`). A local checkout overrides it with
\`aether.local=../aether-infer\` in \`local.properties\` (PLAN.md 4.1).

DSP is available only when the features include \`hexagon\`. The app reads
the engine's error at DSP load and greys the backend out if this AAR lacks
it (PLAN.md 8).
EOF

if grep -q '^aether.version=' "$root/gradle.properties"; then
    sed -i "s/^aether.version=.*/aether.version=$pinned/" "$root/gradle.properties"
else
    printf '\naether.version=%s\n' "$pinned" >> "$root/gradle.properties"
fi

echo "==> pinned $pinned ($sha)"
