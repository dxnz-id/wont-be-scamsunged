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

# The greps above pass even when a quote inside the command is broken — the
# Kotlin still compiles, CI stays green, and the button then fails on the
# phone blaming root. Extract the real command, syntax-check it, and run it
# against a fake /proc with kill replaced by echo (same sandbox trick as
# write-persist.sh).
CMD=$(awk '/fun restartHookedProcesses/{f=1} f && /RootShell\.su\(/{g=1} g{print} g && /^        \)\.ok/{exit}' "$ROOT" \
  | sed -n 's/^[^"]*"//; s/"[^"]*$//p' \
  | tr -d '\n' \
  | sed 's/\\\"/"/g; s/\\\$/$/g')
[ -n "$CMD" ] || { echo "FAIL: could not extract the restart command from $ROOT"; exit 1; }
printf '%s' "$CMD" | sh -n \
  || { echo "FAIL: restart command is not valid shell"; exit 1; }

SANDBOX=$(mktemp -d)
trap 'rm -rf "$SANDBOX"' EXIT
mkdir -p "$SANDBOX/1" "$SANDBOX/2" "$SANDBOX/3"
printf 'com.android.systemui' > "$SANDBOX/1/cmdline"
printf 'com.sec.android.app.launcher' > "$SANDBOX/2/cmdline"
printf 'unrelated.process' > "$SANDBOX/3/cmdline"
RUN=$(printf '%s' "$CMD" | sed "s|/proc/|$SANDBOX/|g; s|kill -9|echo KILL|g")

# SystemUI present: success. SystemUI gone (launcher alone): failure.
sh -c "$RUN" >/dev/null \
  || { echo "FAIL: restart does not report success while SystemUI runs"; exit 1; }
rm "$SANDBOX/1/cmdline"
if sh -c "$RUN" >/dev/null; then
  echo "FAIL: restart reports success without SystemUI"
  exit 1
fi

echo "PASS: restart targets SystemUI + launcher; command extracted and executed"
