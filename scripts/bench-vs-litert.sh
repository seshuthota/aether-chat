#!/usr/bin/env bash
# Gemma 4 E2B on the phone with three engines, by the engine's method
# (aether-infer/docs/benchmarks.md): aether and llama.cpp on the same GGUF
# through aether-infer's bench/compare.sh, then Google's LiteRT-LM on Edge
# Gallery's .litertlm of the same model. Every run starts below COOL_C, on
# cores 2-7 with 6 threads on the CPU, with the screen held on; the median
# and min-max over every repetition of every round are reported.
#
#   scripts/bench-vs-litert.sh OUT
#
# Everything runs on the phone and nothing large crosses USB: the GGUF must
# already be in /data/local/tmp/models, and the .litertlm is copied there on
# the phone from Edge Gallery's storage.
#
# QUICK=1: the CPU only, -p 256 -n 128 -d 0,256, 3 repetitions, one round
# (about 20 minutes). Otherwise the CPU and the GPU, -p 32,256,1024 -n 128
# -d 0,1024, 5 repetitions, two rounds (about an hour).
#
# Settings: GGUF, LITERTLM (paths on the phone), AETHER_BIN (in
# /data/local/tmp/aether), LITERT (the LiteRT-LM checkout with
# bazel-bin/runtime/engine/litert_lm_advanced_main), SPEC (LiteRT-LM speculative
# decoding modes, default "off on"), COOL_C (default 42: the charging phone
# idles at 40-45 °C on the SoC), BACKENDS, LITERT_ONLY=1 (rerun LiteRT-LM
# alone into an OUT that has the other two engines' results).
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
engine=${AETHER_ENGINE:-$root/../aether-infer}
litert=${LITERT:-$HOME/.cache/aether-bench/litert/LiteRT-LM}
out=${1:?usage: scripts/bench-vs-litert.sh OUT}
mkdir -p "$out"
out=$(cd "$out" && pwd)

models=/data/local/tmp/models
gguf=${GGUF:-$models/gemma-4-E2B-it-Q4_K_M.gguf}
edge=/sdcard/Android/data/com.google.ai.edge.gallery/files
litertlm=${LITERTLM:-$models/gemma-4-E2B-it.litertlm}
aether_bin=${AETHER_BIN:-aether-bench-fdb7b38}
remote=/data/local/tmp/litert
export COOL_C=${COOL_C:-42}
spec_modes=${SPEC:-off on}
n_gen=128

if [[ ${QUICK:-0} == 1 ]]; then
    backends=${BACKENDS:-cpu}
    export ARGS="-p 256 -n $n_gen -d 0,256 -r 3" ROUNDS=1
    prompts="256"
    reps=3
else
    backends=${BACKENDS:-cpu gpu}
    export ARGS="-p 32,256,1024 -n $n_gen -d 0,1024 -r 5" ROUNDS=2
    prompts="32 256 1024"
    reps=5
fi

adb get-state >/dev/null 2>&1 || { echo "no phone over adb" >&2; exit 1; }

# One phone run at a time, shared with the engine's adb-run.sh.
exec 9>/tmp/aether-phone.lock
# LOCK_WAIT=SECONDS waits for it instead of giving up.
if [[ -n ${LOCK_WAIT:-} ]]; then
    flock -w "$LOCK_WAIT" 9 || { echo "the phone stayed busy for ${LOCK_WAIT} s" >&2; exit 1; }
else
    flock -n 9 || { echo "another phone run holds /tmp/aether-phone.lock" >&2; exit 1; }
fi

# --- The phone is idle -------------------------------------------------------
if adb shell dumpsys media_session | grep -q 'state=PlaybackState {state=3'; then
    echo "something is playing media on the phone: pause it first" >&2
    exit 1
fi
adb shell am force-stop dev.aether.chatapp
adb shell am force-stop com.google.ai.edge.gallery

# --- Files on the phone ------------------------------------------------------
adb shell "test -f $gguf" || { echo "$gguf is not on the phone" >&2; exit 1; }
if ! adb shell "test -f $litertlm"; then
    src=$(adb shell "find $edge -name gemma-4-E2B-it.litertlm 2>/dev/null | head -1" | tr -d '\r')
    [[ -n $src ]] || { echo "no gemma-4-E2B-it.litertlm in Edge Gallery's storage ($edge)" >&2; exit 1; }
    echo "==> copy $src to $litertlm (on the phone)"
    adb shell "cp '$src' '$litertlm.part' && mv '$litertlm.part' '$litertlm'"
fi
adb shell "test -x /data/local/tmp/aether/$aether_bin" || { echo "/data/local/tmp/aether/$aether_bin is not on the phone" >&2; exit 1; }

# litert_lm_main ignores the --benchmark_* flags (it runs its own short
# prompt once); the advanced runner honours them.
main=$litert/bazel-bin/runtime/engine/litert_lm_advanced_main
[[ -x $main ]] || { echo "build LiteRT-LM first: $main is missing" >&2; exit 1; }
adb shell mkdir -p $remote/cache
# Push only what differs (adb push --sync compares timestamps and sizes).
adb push --sync "$main" $remote/ >/dev/null
adb push --sync "$litert"/prebuilt/android_arm64/*.so $remote/ >/dev/null

# --- Conditions --------------------------------------------------------------
export TEMP_CMD="adb shell 'for z in /sys/class/thermal/thermal_zone*; do case \$(cat \$z/type) in cpu*|gpu*|nsp*|cpuss*) cat \$z/temp;; esac; done'"
export WAKE_CMD="adb shell input keyevent KEYCODE_WAKEUP"
export STATE_CMD="adb shell 'cat /sys/devices/system/cpu/cpu{0,7}/cpufreq/scaling_max_freq; dumpsys battery | grep -E \"level|powered: true\"; dumpsys power | grep -o \"mWakefulness=[A-Za-z]*\"'"
lib=/data/local/tmp/llama.cpp/lib
export LLAMA_BENCH="adb shell LD_LIBRARY_PATH=$lib ADSP_LIBRARY_PATH=$lib /data/local/tmp/llama.cpp/bin/llama-bench"
export AETHER="adb shell cd /data/local/tmp/aether && ./$aether_bin"

# The same cool-down and screen hold as bench/compare.sh, for the LiteRT runs.
hottest() {
    eval "$TEMP_CMD" 2>/dev/null | awk '$1 ~ /^-?[0-9]+$/ && $1 > m { m = $1 } END { printf "%d", m / 1000 }'
}
cool() {
    local t
    t=$(hottest)
    while ((t >= COOL_C)); do
        echo "  cooling: ${t} °C, waiting for < ${COOL_C} °C" >&2
        sleep 15
        t=$(hottest)
    done
    echo "$t"
}
keepalive=
wake() {
    eval "$WAKE_CMD" >/dev/null 2>&1 || true
    (while :; do sleep 20; eval "$WAKE_CMD" >/dev/null 2>&1; done) >/dev/null 2>&1 &
    keepalive=$!
    sleep 2
}
unwake() {
    [[ -n $keepalive ]] && kill "$keepalive" 2>/dev/null
    keepalive=
    return 0
}
trap unwake EXIT

litert_run() { # backend spec prompt iterations -> the tool's output
    local b=$1 spec=$2 p=$3 iters=$4 cpu=
    [[ $b == cpu ]] && cpu="taskset fc"
    local threads=
    [[ $b == cpu ]] && threads="--num_cpu_threads=6"
    adb shell "cd $remote && LD_LIBRARY_PATH=$remote $cpu ./litert_lm_advanced_main \
        --model_path=$litertlm --backend=$b $threads --cache_dir=$remote/cache \
        --benchmark --benchmark_prefill_tokens=$p --benchmark_decode_tokens=$n_gen \
        --num_iterations=$iters --speculative_decoding=$spec --report_peak_memory_footprint 2>&1"
}

for b in $backends; do
    case $b in
        cpu) LLAMA_ARGS="-t 6 -C 0xfc -ngl 0 -dev none"; AETHER_ARGS="-t 6 -C 0xfc" ;;
        gpu) LLAMA_ARGS="-ngl 99 -dev GPUOpenCL"; AETHER_ARGS="-ngl 99" ;;
        *) echo "backend $b: cpu or gpu" >&2; exit 1 ;;
    esac
    if [[ ${LITERT_ONLY:-0} == 1 ]]; then
        # Rerun LiteRT-LM only, next to the GGUF results already in OUT.
        rm -f "$out/$b"/litert-*.log "$out/$b"/warmup-*.log
    else
        echo "==> $b: llama.cpp and aether $(date +%T)"
        LLAMA_ARGS=$LLAMA_ARGS AETHER_ARGS=$AETHER_ARGS "$engine/bench/compare.sh" "$out/$b" "$gguf"
    fi

    echo "==> $b: LiteRT-LM $(date +%T)"
    {
        echo
        echo "litert_lm_advanced_main: LiteRT-LM $(git -C "$litert" describe --tags 2>/dev/null), $litertlm"
        echo "litert args: --backend=$b$([[ $b == cpu ]] && echo ' --num_cpu_threads=6, taskset fc'), $reps repetitions + 1 warm-up iteration per run, speculative decoding: $spec_modes"
    } >>"$out/$b/conditions.txt"
    # Untimed: builds the weight and GPU program caches once per mode.
    for spec in $spec_modes; do
        echo "  warm-up, spec $spec" >&2
        litert_run "$b" "$spec" 32 1 >"$out/$b/warmup-spec$spec.log" || true
    done
    for ((round = 1; round <= ROUNDS; round++)); do
        for p in $prompts; do
            for spec in $spec_modes; do
                t=$(cool)
                log="$out/$b/litert-$b-spec$spec-p$p-r$round.log"
                echo "round $round, LiteRT-LM spec $spec, p$p (start ${t} °C)" | tee -a "$out/$b/conditions.txt" >&2
                wake
                if ! litert_run "$b" "$spec" "$p" $((reps + 1)) >"$log"; then
                    echo "  failed: see $log" | tee -a "$out/$b/conditions.txt" >&2
                fi
                unwake
                echo "  end ${t} -> $(hottest) °C" >>"$out/$b/conditions.txt"
            done
        done
    done
done

{
    echo "# Gemma 4 E2B on the phone: aether, llama.cpp and LiteRT-LM"
    echo
    echo "- Phone: $(adb shell getprop ro.product.model | tr -d '\r'), Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
    echo "- aether: \`$aether_bin\` on \`$(basename "$gguf")\`"
    echo "- llama.cpp: $(adb shell cat /data/local/tmp/llama.cpp/BUILD.txt 2>/dev/null | head -1 | tr -d '\r') on the same file"
    echo "- LiteRT-LM: $(git -C "$litert" describe --tags 2>/dev/null) \`litert_lm_advanced_main\` on Edge Gallery's \`$(basename "$litertlm")\`"
    echo "- Args: \`$ARGS\`, $ROUNDS round(s), cooled below $COOL_C °C before every run"
    echo "- The files differ: a Q4_K_M GGUF against Google's own conversion with its own quantization, so this compares each engine with the file it is built for."
    echo
    N_GEN=$n_gen python3 -I "$root/scripts/litert_bench.py" table "$out"
} >"$out/summary.md"
echo "==> $out/summary.md"
