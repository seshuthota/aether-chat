#!/usr/bin/env bash
# Builds an unmodified llama.cpp for the phone, the reference that
# scripts/bench-vs-llama.sh compares the engine with: one build with its CPU,
# OpenCL (Adreno) and Hexagon (NPU) backends, configured by llama.cpp's own
# Snapdragon preset (docs/backend/snapdragon/CMakeUserPresets.json,
# arm64-android-snapdragon-release) with this machine's NDK and SDKs instead
# of its Docker image.
#
#   scripts/build-llama-cpp.sh [commit]
#
# The build comes from a clean worktree of $LLAMA_CPP (default ~/llama.cpp)
# at the commit (default: that checkout's HEAD, without its local changes),
# so a modified checkout never ends up in a published comparison. Installs to
# $BENCH_CACHE/llama.cpp-<commit>/ (default ~/.cache/aether-bench) and prints
# that path; an existing install is reused.
#
# Only the DSP library for $HTP_ARCH (default v79, the Snapdragon 8 Elite)
# is built.
#
# Environment: ANDROID_NDK_ROOT (default: the newest NDK under ~/Android/Sdk),
# OPENCL_SDK_ROOT (default ~/opencl-sdk: OpenCL-Headers/ and lib/libOpenCL.so),
# HEXAGON_SDK_ROOT (default ~/.hexagon-sdk/6.4.0.2), HEXAGON_TOOLS_ROOT.
set -euo pipefail

src=${LLAMA_CPP:-$HOME/llama.cpp}
cache=${BENCH_CACHE:-$HOME/.cache/aether-bench}
commit=$(git -C "$src" rev-parse --short=9 "${1:-HEAD}")
prefix=$cache/llama.cpp-$commit

if [ -x "$prefix/bin/llama-bench" ]; then
    echo "$prefix"
    exit 0
fi

ndk=${ANDROID_NDK_ROOT:-$(ls -d "$HOME"/Android/Sdk/ndk/* | sort -V | tail -1)}
opencl=${OPENCL_SDK_ROOT:-$HOME/opencl-sdk}
hexagon=${HEXAGON_SDK_ROOT:-$HOME/.hexagon-sdk/6.4.0.2}
htp=${HTP_ARCH:-v79}
hexagon_tools=${HEXAGON_TOOLS_ROOT:-$(ls -d "$hexagon"/tools/HEXAGON_Tools/* | sort -V | tail -1)}
for d in "$ndk" "$opencl" "$hexagon" "$hexagon_tools"; do
    [ -d "$d" ] || { echo "missing $d" >&2; exit 1; }
done

mkdir -p "$cache"
tree=$cache/src-$commit
build=$cache/build-$commit
cleanup() {
    git -C "$src" worktree remove --force "$tree" >/dev/null 2>&1 || true
    rm -rf "$build"
}
trap cleanup EXIT
git -C "$src" worktree remove --force "$tree" >/dev/null 2>&1 || true
git -C "$src" worktree add --detach "$tree" "$commit" >&2

cp "$tree/docs/backend/snapdragon/CMakeUserPresets.json" "$tree/"
(
    cd "$tree"
    export ANDROID_NDK_ROOT=$ndk OPENCL_SDK_ROOT=$opencl HEXAGON_SDK_ROOT=$hexagon HEXAGON_TOOLS_ROOT=$hexagon_tools
    # The preset finds OpenCL through CMAKE_PREFIX_PATH; this machine's SDK
    # keeps its headers in OpenCL-Headers/, so they are named directly.
    cmake --preset arm64-android-snapdragon-release -B "$build" \
        -DOpenCL_INCLUDE_DIR="$opencl/OpenCL-Headers" \
        -DOpenCL_LIBRARY="$opencl/lib/libOpenCL.so" >&2
    # llama-bench and the DSP library of the phone's Hexagon generation only
    # ($HTP_ARCH, v79 on the Snapdragon 8 Elite): the preset's `all` also
    # builds v85, which needs Hexagon SDK 6.7's tools.
    cmake --build "$build" -j"$(nproc)" --target llama-bench "htp-$htp" >&2
)
mkdir -p "$prefix/bin" "$prefix/lib"
cp "$build/bin/llama-bench" "$prefix/bin/"
find "$build" -name '*.so' \( -path '*/bin/*' -o -name 'libggml-htp-*.so' \) -exec cp {} "$prefix/lib/" \;
{
    echo "llama.cpp $commit ($(git -C "$src" log -1 --format='%ad %s' --date=short "$commit"))"
    echo "preset: arm64-android-snapdragon-release"
    echo "ndk: $ndk"
    echo "hexagon sdk: $hexagon (DSP library: $htp only)"
    echo "built: $(date -u +%FT%TZ)"
} > "$prefix/BUILD.txt"
echo "$prefix"
