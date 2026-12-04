#!/bin/sh
# Regression: writePersist must replace only the algorithm line in
# system.prop, never clobber the file — the module's blur-on lines live
# there too. Extracts and runs the production command from RootShell.kt.
set -e
cd "$(dirname "$0")/.."

K=androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/RootShell.kt
PROP=$(sed -n 's/.*const val PROP = "\(.*\)".*/\1/p' "$K")
MODULE_DIR=$(sed -n 's/.*const val MODULE_DIR = "\(.*\)".*/\1/p' "$K")
RAW=$(awk '/fun writePersist/{f=1} f && /RootShell\.su\(/{print; exit}' "$K")
CMD=$(printf '%s' "$RAW" | sed 's/.*RootShell\.su("//; s/").ok.*//')

if [ -z "$PROP" ] || [ -z "$MODULE_DIR" ] || [ -z "$CMD" ]; then
  echo "FAIL: could not extract writePersist command from $K"
  exit 1
fi

# Sandbox: point the command at a temp dir instead of /data/adb.
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/mod"
CMD=$(printf '%s' "$CMD" | sed "s|\\\$MODULE_DIR|$TMP/mod|g; s|\\\$PROP|$PROP|g; s|\\\$algo|kawase2|g")

# Exactly what the module ships after Task 1.
printf '%s\n' \
  'ro.surface_flinger.supports_background_blur=1' \
  'ro.surface_flinger.blur_disabled_by_default=0' \
  "$PROP=gaussian" > "$TMP/mod/system.prop"

sh -c "$CMD" || { echo "FAIL: production command exited non-zero"; exit 1; }

lines=$(wc -l < "$TMP/mod/system.prop" | tr -d ' ')
if [ "$lines" -ne 3 ]; then
  echo "FAIL: expected 3 lines, got $lines — system.prop was clobbered:"
  cat "$TMP/mod/system.prop"
  exit 1
fi
grep -qx 'ro.surface_flinger.supports_background_blur=1' "$TMP/mod/system.prop" || { echo "FAIL: blur-on line lost"; exit 1; }
grep -qx 'ro.surface_flinger.blur_disabled_by_default=0' "$TMP/mod/system.prop" || { echo "FAIL: blur_disabled line lost"; exit 1; }
grep -qx "$PROP=kawase2" "$TMP/mod/system.prop" || { echo "FAIL: algorithm not updated"; cat "$TMP/mod/system.prop"; exit 1; }

echo "PASS: writePersist preserves system.prop, updates only the algorithm line"
