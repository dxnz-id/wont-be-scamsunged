#!/bin/sh
# The keep/migrate path in customize.sh copies an old system.prop over the
# shipped one. Old files (v1.0.4/v1.0.5, the legacy scamsunged-algo module)
# carry only the algorithm line — the two blur-switch lines must survive the
# copy, an explicit value must not be overwritten, and a complete file must
# pass through untouched. Runs the real customize.sh against sandbox paths.
set -e
cd "$(dirname "$0")/.."

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

ui_print() { :; }   # flash-log chatter, irrelevant here
MODPATH="$TMP/mod"
LEGACY="$TMP/legacy"
SELF="$TMP/live"
BOOTMODE="false"    # keeps every pm call out of the test
mkdir -p "$MODPATH" "$LEGACY" "$SELF"

shipped() {
  printf '%s\n' \
    'ro.surface_flinger.supports_background_blur=1' \
    'ro.surface_flinger.blur_disabled_by_default=0' \
    'debug.renderengine.blur_algorithm=gaussian' > "$MODPATH/system.prop"
}
lines() { wc -l < "$MODPATH/system.prop" | tr -d ' '; }

# A. Legacy module present, algorithm-only file: migrated, switch lines back.
printf '%s\n' 'debug.renderengine.blur_algorithm=kawase2' > "$LEGACY/system.prop"
shipped
. module/customize.sh
[ "$(lines)" -eq 3 ] || { echo "FAIL: legacy migrate left $(lines) lines:"; cat "$MODPATH/system.prop"; exit 1; }
grep -qx 'ro.surface_flinger.supports_background_blur=1' "$MODPATH/system.prop" || { echo "FAIL: legacy migrate lost supports_background_blur"; exit 1; }
grep -qx 'ro.surface_flinger.blur_disabled_by_default=0' "$MODPATH/system.prop" || { echo "FAIL: legacy migrate lost blur_disabled_by_default"; exit 1; }
grep -qx 'debug.renderengine.blur_algorithm=kawase2' "$MODPATH/system.prop" || { echo "FAIL: legacy migrate lost the migrated algorithm"; exit 1; }

# B. Re-flash over an algorithm-only live file: kept, switch lines back.
rm -rf "$LEGACY"
printf '%s\n' 'debug.renderengine.blur_algorithm=kawase' > "$SELF/system.prop"
shipped
. module/customize.sh
[ "$(lines)" -eq 3 ] || { echo "FAIL: re-flash keep left $(lines) lines:"; cat "$MODPATH/system.prop"; exit 1; }
grep -qx 'debug.renderengine.blur_algorithm=kawase' "$MODPATH/system.prop" || { echo "FAIL: re-flash did not keep the chosen algorithm"; exit 1; }
grep -qx 'ro.surface_flinger.supports_background_blur=1' "$MODPATH/system.prop" || { echo "FAIL: re-flash lost supports_background_blur"; exit 1; }

# C. Complete live file: passes through, no duplicate lines, values intact.
printf '%s\n' \
  'ro.surface_flinger.supports_background_blur=0' \
  'ro.surface_flinger.blur_disabled_by_default=1' \
  'debug.renderengine.blur_algorithm=kawase2' > "$SELF/system.prop"
shipped
. module/customize.sh
[ "$(lines)" -eq 3 ] || { echo "FAIL: complete file gained lines ($(lines)):"; cat "$MODPATH/system.prop"; exit 1; }
grep -qx 'ro.surface_flinger.supports_background_blur=0' "$MODPATH/system.prop" || { echo "FAIL: explicit supports value not preserved"; exit 1; }
grep -qx 'debug.renderengine.blur_algorithm=kawase2' "$MODPATH/system.prop" || { echo "FAIL: complete file's algorithm not preserved"; exit 1; }

echo "PASS: install keep/migrate restores absent switch lines, preserves present ones"
