#!/usr/bin/env bash
# The app's catalog models, measured on the phone with the engine the app
# pins and with an unmodified llama.cpp, on the CPU, the GPU and the DSP/NPU.
# The method is the engine's (aether-infer/docs/benchmarks.md): the same GGUF
# file for both, cores 2-7, the screen held on, the SoC cooled below COOL_C
# before every run, two rounds in opposite engine order, -r repetitions, the
# median and min-max reported. Each (model, backend) runs through the
# engine's bench/compare.sh.
#
#   scripts/bench-vs-llama.sh OUT [catalog-id ...]
#
# OUT gets one directory per backend with compare.sh's JSON, conditions.txt
# and table.md, and OUT/summary.md with every table and the build facts.
# Catalog ids default to every catalog model; a backend the catalog does not
# list for a model is skipped.
#
# Needs: the phone over adb; the engine checkout ($AETHER_ENGINE, default
# ../aether-infer), from which the commit gradle.properties pins is built in a
# worktree of its own (ENGINE_COMMIT overrides); llama.cpp from
# scripts/build-llama-cpp.sh (built here when missing). Model files are taken
# from $MODEL_DIRS (default: the engine's testdata/gguf and
# ~/.cache/aether-bench/models) when their SHA-256 matches the catalog, and
# downloaded from the catalog's pinned revision otherwise.
#
# Settings: ARGS (default "-p 64,256,512 -n 128 -d 0,512 -r 5"), COOL_C
# (default 40), ROUNDS (default 2), BACKENDS (default "cpu gpu dsp").
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
engine=${AETHER_ENGINE:-$root/../aether-infer}
cache=${BENCH_CACHE:-$HOME/.cache/aether-bench}
out=${1:?usage: scripts/bench-vs-llama.sh OUT [catalog-id ...]}
shift
mkdir -p "$out"
out=$(cd "$out" && pwd)
ids=("$@")
backends=${BACKENDS:-cpu gpu dsp}
export ARGS=${ARGS:--p 64,256,512 -n 128 -d 0,512 -r 5}
export COOL_C=${COOL_C:-40} ROUNDS=${ROUNDS:-2}

adb get-state >/dev/null 2>&1 || { echo "no phone over adb" >&2; exit 1; }

# One phone run at a time, shared with the engine's adb-run.sh.
exec 9>/tmp/aether-phone.lock
flock 9

# --- The engine the app pins -------------------------------------------------
# Built from a worktree at that commit (ENGINE_COMMIT overrides), so the
# checkout's branch and uncommitted work never reach the numbers; the
# target directory is kept in the cache between runs.
head=${ENGINE_COMMIT:-$(sed -n 's/^aether.version=.*-\([0-9a-f]*\)$/\1/p' "$root/gradle.properties")}
head=$(git -C "$engine" rev-parse --short=7 "$head^{commit}")
tree=$cache/aether-$head
git -C "$engine" worktree remove --force "$tree" >/dev/null 2>&1 || true
git -C "$engine" worktree add --detach "$tree" "$head" >/dev/null
trap 'git -C "$engine" worktree remove --force "$tree" >/dev/null 2>&1 || true' EXIT
# .cargo/config.toml is gitignored (it names this machine's NDK linker).
[ -f "$engine/.cargo/config.toml" ] && mkdir -p "$tree/.cargo" && cp "$engine/.cargo/config.toml" "$tree/.cargo/"
echo "==> aether CLI at $head (vulkan hexagon)"
(cd "$tree" && CARGO_TARGET_DIR=$cache/aether-target cargo build -q --release --target aarch64-linux-android --features "vulkan hexagon" -p aether-cli --bin aether)
aether_bin=$cache/aether-target/aarch64-linux-android/release/aether

# --- llama.cpp ---------------------------------------------------------------
llama=$("$root/scripts/build-llama-cpp.sh" | tail -1)
echo "==> llama.cpp $(head -1 "$llama/BUILD.txt")"

# --- Models ------------------------------------------------------------------
mapfile -t entries < <(python3 -I - "$root/app/src/main/assets/catalog.json" "${ids[@]}" <<'EOF'
import json, sys
models = json.load(open(sys.argv[1]))["models"]
want = sys.argv[2:]
for m in models:
    if not want or m["id"] in want:
        print("\t".join([m["id"], m["repo"], m["revision"], m["file"], m["sha256"], str(m["size"]), ",".join(m["backends"])]))
unknown = set(want) - {m["id"] for m in models}
if unknown:
    sys.exit("not in the catalog: " + ", ".join(sorted(unknown)))
EOF
)
dirs=${MODEL_DIRS:-$engine/testdata/gguf:$cache/models}
mkdir -p "$cache/models"

find_model() { # file sha256 -> a local path with that hash, or nothing
    local IFS=:
    for d in $dirs; do
        if [ -f "$d/$1" ] && [ "$(sha256sum "$d/$1" | cut -d' ' -f1)" = "$2" ]; then
            echo "$d/$1"
            return
        fi
    done
}

remote_models=/data/local/tmp/models
adb shell mkdir -p "$remote_models" /data/local/tmp/aether /data/local/tmp/llama.cpp
declare -A local_path
for e in "${entries[@]}"; do
    IFS=$'\t' read -r id repo rev file sha size _ <<<"$e"
    path=$(find_model "$file" "$sha")
    if [ -z "$path" ]; then
        free=$(df --output=avail -B1 "$cache/models" | tail -1)
        if [ "$free" -lt $((size + 2 * 1024 * 1024 * 1024)) ]; then
            echo "not enough disk for $file ($((size >> 20)) MiB, $((free >> 20)) MiB free)" >&2
            exit 1
        fi
        echo "==> download $repo/$file@${rev:0:8}"
        curl -fL --retry 3 -o "$cache/models/$file.part" "https://huggingface.co/$repo/resolve/$rev/$file"
        [ "$(sha256sum "$cache/models/$file.part" | cut -d' ' -f1)" = "$sha" ] || { echo "$file: SHA-256 mismatch" >&2; exit 1; }
        mv "$cache/models/$file.part" "$cache/models/$file"
        path=$cache/models/$file
    fi
    local_path[$id]=$path
done

# The phone keeps the files between runs: push only what is missing or differs.
for e in "${entries[@]}"; do
    IFS=$'\t' read -r id _ _ file _ size _ <<<"$e"
    # stat fails while the phone has no copy yet: that means "push it".
    have=$(adb shell "stat -c %s $remote_models/$file 2>/dev/null || true" | tr -d '\r')
    if [ "$have" != "$size" ]; then
        echo "==> push $file"
        adb push "${local_path[$id]}" "$remote_models/$file" >/dev/null
    fi
done
adb push "$aether_bin" /data/local/tmp/aether/aether >/dev/null
adb push --sync "$llama/." /data/local/tmp/llama.cpp/ >/dev/null

# --- Runs --------------------------------------------------------------------
lib=/data/local/tmp/llama.cpp/lib
export LLAMA_BENCH="adb shell LD_LIBRARY_PATH=$lib ADSP_LIBRARY_PATH=$lib /data/local/tmp/llama.cpp/bin/llama-bench"
export AETHER="adb shell cd /data/local/tmp/aether && ./aether"
export TEMP_CMD="adb shell 'cat /sys/class/thermal/thermal_zone*/temp'"
export WAKE_CMD="adb shell input keyevent KEYCODE_WAKEUP"
export STATE_CMD="adb shell 'cat /sys/devices/system/cpu/cpu{0,7}/cpufreq/scaling_max_freq; dumpsys battery | grep -E \"level|powered: true\"; dumpsys power | grep -o \"mWakefulness=[A-Za-z]*\"'"

for b in $backends; do
    models=()
    for e in "${entries[@]}"; do
        IFS=$'\t' read -r _ _ _ file _ _ listed <<<"$e"
        [[ ",$listed," == *",$b,"* ]] && models+=("$remote_models/$file")
    done
    [ ${#models[@]} -gt 0 ] || continue
    case $b in
        cpu) LLAMA_ARGS="-t 6 -C 0xfc -ngl 0 -dev none"; AETHER_ARGS="-t 6 -C 0xfc" ;;
        gpu) LLAMA_ARGS="-ngl 99 -dev GPUOpenCL"; AETHER_ARGS="-ngl 99" ;;
        dsp) LLAMA_ARGS="-ngl 99 -dev HTP0"; AETHER_ARGS="-dev dsp" ;;
    esac
    echo "==> $b: ${#models[@]} models"
    LLAMA_ARGS=$LLAMA_ARGS AETHER_ARGS=$AETHER_ARGS "$engine/bench/compare.sh" "$out/$b" "${models[@]}"
done

{
    echo "# Aether $head against llama.cpp on the phone"
    echo
    echo "- Phone: $(adb shell getprop ro.product.model | tr -d '\r'), Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
    echo "- Aether: \`$head\` (the app's pinned engine), \`--features \"vulkan hexagon\"\`"
    echo "- llama.cpp: $(head -1 "$llama/BUILD.txt"), unmodified, preset arm64-android-snapdragon-release"
    echo "- Args: \`$ARGS\`, $ROUNDS rounds in opposite order, cooled below $COOL_C °C"
    for b in $backends; do
        [ -f "$out/$b/table.md" ] || continue
        echo
        echo "## $b"
        echo
        cat "$out/$b/table.md"
    done
} >"$out/summary.md"
echo "==> $out/summary.md"
