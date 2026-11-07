#!/usr/bin/env bash
# Pushes a tiny model to the app's external files and runs the instrumented
# tests. Takes the shared phone lock so app tests never run beside an engine
# benchmark (PLAN.md 11.2).
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
model=${1:-$root/../aether-infer/testdata/gguf/smollm2-135m-q4_0.gguf}
lock=/tmp/aether-phone.lock

exec 9>"$lock"
flock -n 9 || {
    echo "phone lock is held ($lock); a benchmark or another test is running" >&2
    exit 1
}

[ -f "$model" ] || {
    echo "no model at $model" >&2
    exit 1
}

adb wait-for-device
temp=$(adb shell cat /sys/class/thermal/thermal_zone0/temp 2>/dev/null | tr -d '\r' || true)
echo "SoC temperature: ${temp:-unknown}"

adb shell mkdir -p /sdcard/Android/data/dev.aether.chatapp/files
adb push "$model" /sdcard/Android/data/dev.aether.chatapp/files/test.gguf

(cd "$root" && ./gradlew connectedDebugAndroidTest)
