#!/bin/sh
# The restart button kills by exact /proc cmdline. Dropping a name still
# compiles, still runs, and still reports success — that process just keeps
# its old hook with nothing said anywhere.
set -e
cd "$(dirname "$0")/.."

ROOT=androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/RootShell.kt
SCREEN=androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/BlurScreen.kt

[ -f "$ROOT" ] || { echo "FAIL: RootShell.kt missing"; exit 1; }
grep -q 'com.android.systemui' "$ROOT" \
  || { echo "FAIL: restart does not match com.android.systemui"; exit 1; }
grep -q 'com.sec.android.app.launcher' "$ROOT" \
  || { echo "FAIL: restart does not match com.sec.android.app.launcher"; exit 1; }

grep -q 'restartHookedProcesses' "$SCREEN" \
  || { echo "FAIL: BlurScreen does not call restartHookedProcesses"; exit 1; }

echo "PASS: restart targets SystemUI + launcher"
