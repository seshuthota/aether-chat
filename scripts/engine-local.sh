#!/usr/bin/env bash
# One command from a native change in a local engine checkout to a debug build
# on the phone: rebuild the engine's .so files into its module, then install
# this app against the local checkout.
#
# Needs aether.local=../aether-infer in local.properties (PLAN.md 4.1).
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
engine=${AETHER_ENGINE:-$root/../aether-infer}

grep -q '^aether.local=' "$root/local.properties" 2>/dev/null || {
    echo "local.properties has no aether.local= line; the app would use the pinned AAR." >&2
    echo "Add: aether.local=../aether-infer" >&2
    exit 1
}
[ -x "$engine/scripts/android-native.sh" ] || {
    echo "engine checkout not found at $engine (set AETHER_ENGINE)" >&2
    exit 1
}

echo "==> native libs in $engine"
(cd "$engine" && scripts/android-native.sh)

echo "==> installDebug"
(cd "$root" && ./gradlew installDebug)
