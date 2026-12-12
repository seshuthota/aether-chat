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

# With aether.local the app takes the engine checkout's Kotlin as it is now but
# its native library as it was last compiled (aether-infer/scripts/android-native.sh).
# An old one runs, and quietly ignores what was added since: MiniCPM5's
# predictor went unused for a whole run that way (2026-12-12).
local_engine=$(sed -n 's/^aether\.local=//p' "$root/local.properties" 2>/dev/null | head -1)
if [ -n "$local_engine" ] && [ "${AETHER_PINNED:-}" != 1 ]; then
    case $local_engine in /*) ;; *) local_engine=$root/$local_engine ;; esac
    lib=$(find "$local_engine/android/aether" -path '*arm64-v8a/libaether.so' -not -path '*/intermediates/*' -printf '%T@ %p\n' | sort -rn | head -1 | cut -d' ' -f2-)
    newer=$(find "$local_engine/crates" "$local_engine/android/aether/src/main/cpp" -type f \( -name '*.rs' -o -name '*.c' \) ${lib:+-newer "$lib"} | head -1)
    if [ -z "$lib" ] || [ -n "$newer" ]; then
        echo "the local engine's native library is older than its source (${newer:-no library})." >&2
        echo "build it (aether-infer/scripts/android-native.sh), or test the pinned engine: AETHER_PINNED=1 $0" >&2
        exit 1
    fi
    echo "engine: the local checkout ($local_engine)"
else
    echo "engine: pinned $(sed -n 's/^aether\.version=//p' "$root/gradle.properties")"
fi

(cd "$root" && ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest)

app_apk=$root/app/build/outputs/apk/debug/app-debug.apk
test_apk=$root/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

# The phone's app may be signed with the release key (keystore.properties)
# rather than the debug key. Installing over it needs the same key, and the
# other way out, an uninstall, deletes the models and chats. So when the
# installed app's certificate is the release key's, sign both APKs with it.
props=$root/keystore.properties
if [ -f "$props" ] && adb shell pm path "$pkg" >/dev/null 2>&1; then
    tools=$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/* | sort -V | tail -1)
    prop() { sed -n "s/^$1=//p" "$props" | head -1; }
    ks=$(prop storeFile)
    signed=$(mktemp -d "${TMPDIR:-/tmp}/aether-signed.XXXXXX")
    adb pull "$(adb shell pm path "$pkg" | head -1 | sed 's/^package://' | tr -d '\r')" "$signed/installed.apk" >/dev/null
    installed=$("$tools/apksigner" verify --print-certs "$signed/installed.apk" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
    release=$(AETHER_KS_PASS=$(prop storePassword) keytool -list -keystore "$ks" -alias "$(prop keyAlias)" \
        -storepass:env AETHER_KS_PASS -v 2>/dev/null | sed -n 's/^.*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f')
    if [ -n "$installed" ] && [ "$installed" = "$release" ]; then
        echo "the phone's app has the release key; signing the test APKs with it"
        for apk in "$app_apk" "$test_apk"; do
            AETHER_KS_PASS=$(prop storePassword) AETHER_KEY_PASS=$(prop keyPassword) "$tools/apksigner" sign \
                --ks "$ks" --ks-key-alias "$(prop keyAlias)" \
                --ks-pass env:AETHER_KS_PASS --key-pass env:AETHER_KEY_PASS \
                --out "$signed/$(basename "$apk")" "$apk"
        done
        app_apk=$signed/app-debug.apk
        test_apk=$signed/app-debug-androidTest.apk
    fi
fi

adb install -r "$app_apk" >/dev/null
adb install -r "$test_apk" >/dev/null

# run-as needs the debug build. /data/local/tmp is 0771 shell-only, so
# open it for the app's uid to cp the file into its own files/; no stdin
# redirection or quoting that adb's remote shell would lose.
adb push "$model" /data/local/tmp/aether-test.gguf >/dev/null
adb shell chmod 755 /data/local/tmp

# Talk's device tests (DuplexHostDeviceTest, TalkServiceDeviceTest) read the
# LFM3 Duplex files where the engine's tests keep them: they are a
# non-commercial release, never in this repo, the APKs or the app's own
# filesDir/duplex/ (the user's imports). aether-infer's
# scripts/duplex-phone.sh pushes them; here they are only made readable to
# the app's uid for the run (adb push may keep a 0600 mode).
duplex=/data/local/tmp/aether/duplex
if adb shell "[ -f $duplex/duplex.json ]" 2>/dev/null; then
    adb shell "chmod 755 /data/local/tmp/aether $duplex && chmod a+r $duplex/*" >/dev/null 2>&1 || true
    echo "duplex files: $duplex (the Talk device tests run)"
else
    echo "duplex files: none in $duplex; the Talk device tests will SKIP (aether-infer/scripts/duplex-phone.sh)"
fi
# MoeDeviceTest (docs/moe.md X0) reads MiniCPM5, its expert pack and its
# predictor where the engine's scripts leave them; made readable here.
moe=/data/local/tmp/aether/MiniCPM5-15B-A2.5B-Q4_K_M.gguf
if adb shell "[ -f $moe ]" 2>/dev/null; then
    adb shell "chmod 755 /data/local/tmp/aether && chmod a+r /data/local/tmp/aether/MiniCPM5-*" >/dev/null 2>&1 || true
    echo "MiniCPM5 files: /data/local/tmp/aether (MoeDeviceTest runs)"
else
    echo "MiniCPM5 files: none; MoeDeviceTest will SKIP"
fi
# Long replies (reasoning on one core) take minutes: with the screen off,
# the cached-app freezer stops the test process (do_freezer_trap) and the
# run hangs. Keep the screen on for the run and restore the setting after.
stay_on=$(adb shell settings get global stay_on_while_plugged_in | tr -d '\r')
adb shell svc power stayon true
adb shell input keyevent KEYCODE_WAKEUP
cleanup() {
    adb shell chmod 771 /data/local/tmp >/dev/null 2>&1 || true
    adb shell rm -f /data/local/tmp/aether-test.gguf /data/local/tmp/aether-eval.gguf >/dev/null 2>&1 || true
    adb shell settings put global stay_on_while_plugged_in "${stay_on:-0}" >/dev/null 2>&1 || true
}
trap cleanup EXIT
adb shell "run-as $pkg mkdir -p files"
adb shell "run-as $pkg cp /data/local/tmp/aether-test.gguf files/test.gguf"
host_sum=$(md5sum "$model" | cut -d' ' -f1)
phone_sum=$(adb shell "run-as $pkg md5sum files/test.gguf" | tr -d '\r' | cut -d' ' -f1)
[ "$host_sum" = "$phone_sum" ] || {
    echo "model copy mismatch ($host_sum vs $phone_sum)" >&2
    exit 1
}

# ChatTemplateDeviceTest's instruct models, kept out of the library in
# files/eval/; each is copied when the host has it and the phone's copy
# differs in size (Gemma 4 is 2.8 GB).
gguf=$root/../aether-infer/testdata/gguf
adb shell "run-as $pkg mkdir -p files/eval"
for name in smollm2-360m-instruct-q8_0.gguf LFM3-1.7B-Q4_K_M.gguf gemma-4-E2B-it-Q4_0.gguf Supra2.5-65M-fixed.Q4_0.gguf; do
    [ -f "$gguf/$name" ] || continue
    want=$(stat -c %s "$gguf/$name")
    have=$(adb shell "run-as $pkg stat -c %s files/eval/$name 2>/dev/null" | tr -d '\r' || true)
    [ "$have" = "$want" ] && continue
    echo "copying $name to files/eval/"
    adb push "$gguf/$name" /data/local/tmp/aether-eval.gguf >/dev/null
    adb shell "run-as $pkg cp /data/local/tmp/aether-eval.gguf files/eval/$name"
    adb shell rm -f /data/local/tmp/aether-eval.gguf
done

# TEST_CLASS=dev.aether.chatapp.SomeTest (or Class#method) runs only that.
filter=${TEST_CLASS:+-e class $TEST_CLASS}
# TEST_ARGS="-e moeCores 6-7" passes arguments on to the tests.
filter="$filter ${TEST_ARGS:-}"
# vivo's freezer (do_freezer_trap) stops a test process that has no
# screen in front, even with the phone awake and charging, and the run then
# hangs. am instrument starts the process, so once it is up, bring the
# app's own activity to the front: a foreground app is not frozen.
log=$(mktemp "${TMPDIR:-/tmp}/aether-instrument.XXXXXX")
adb shell am instrument -w $filter "$test_pkg/$runner" > "$log" &
instrument=$!
for _ in $(seq 1 30); do
    adb shell pidof "$pkg" >/dev/null 2>&1 && break
    sleep 1
done
adb shell am start -n "$pkg/.MainActivity" >/dev/null 2>&1 || true
wait "$instrument" || true
out=$(cat "$log")
rm -f "$log"
echo "$out"
if echo "$out" | grep -q "FAILURES!!!"; then
    echo "instrumented tests failed" >&2
    exit 1
fi
echo "$out" | grep -q "OK (" || {
    echo "instrumented tests did not report OK" >&2
    exit 1
}
