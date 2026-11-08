#!/usr/bin/env bash
# Installs the debug app and test APK, copies a tiny model into the app's
# internal files, and runs the instrumented tests. Takes the shared phone
# lock so app tests never run beside an engine benchmark (PLAN.md 11.2).
#
# Internal storage, not the external folder: the app's default model folder
# is files/ (PLAN.md 7.1), and it avoids FUSE for the memory-mapped file.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
model=${1:-$root/../aether-infer/testdata/gguf/smollm2-135m-q4_0.gguf}
lock=/tmp/aether-phone.lock
pkg=dev.aether.chatapp
test_pkg=dev.aether.chatapp.test
runner=androidx.test.runner.AndroidJUnitRunner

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
if [ -z "${ANDROID_SERIAL:-}" ]; then
    serial=$(adb devices | awk '$2 == "device" && $1 !~ /^emulator-/ { print $1; exit }')
    [ -n "$serial" ] || {
        echo "no phone (non-emulator) connected; set ANDROID_SERIAL" >&2
        exit 1
    }
    export ANDROID_SERIAL=$serial
fi
echo "phone: $ANDROID_SERIAL"
temp=$(adb shell cat /sys/class/thermal/thermal_zone0/temp 2>/dev/null | tr -d '\r' || true)
echo "SoC temperature: ${temp:-unknown}"

(cd "$root" && ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest)

adb install -r "$root/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
adb install -r "$root/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" >/dev/null

# run-as needs the debug build. /data/local/tmp is 0771 shell-only, so
# open it for the app's uid to cp the file into its own files/; no stdin
# redirection or quoting that adb's remote shell would lose.
adb push "$model" /data/local/tmp/aether-test.gguf >/dev/null
adb shell chmod 755 /data/local/tmp
trap 'adb shell chmod 771 /data/local/tmp >/dev/null 2>&1 || true; adb shell rm -f /data/local/tmp/aether-test.gguf >/dev/null 2>&1 || true' EXIT
adb shell "run-as $pkg mkdir -p files"
adb shell "run-as $pkg cp /data/local/tmp/aether-test.gguf files/test.gguf"
host_sum=$(md5sum "$model" | cut -d' ' -f1)
phone_sum=$(adb shell "run-as $pkg md5sum files/test.gguf" | tr -d '\r' | cut -d' ' -f1)
[ "$host_sum" = "$phone_sum" ] || {
    echo "model copy mismatch ($host_sum vs $phone_sum)" >&2
    exit 1
}

# ChatTemplateDeviceTest's SmolLM2-360M-Instruct, kept out of the library.
instruct=$root/../aether-infer/testdata/gguf/smollm2-360m-instruct-q8_0.gguf
if [ -f "$instruct" ]; then
    adb push "$instruct" /data/local/tmp/aether-instruct.gguf >/dev/null
    adb shell "run-as $pkg mkdir -p files/eval"
    adb shell "run-as $pkg cp /data/local/tmp/aether-instruct.gguf files/eval/smollm2-360m-instruct-q8_0.gguf"
    adb shell rm -f /data/local/tmp/aether-instruct.gguf
fi

out=$(adb shell am instrument -w "$test_pkg/$runner")
echo "$out"
if echo "$out" | grep -q "FAILURES!!!"; then
    echo "instrumented tests failed" >&2
    exit 1
fi
echo "$out" | grep -q "OK (" || {
    echo "instrumented tests did not report OK" >&2
    exit 1
}
