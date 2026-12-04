#!/bin/sh
# Task 1 test: system.prop must pin the blur switch on, above the algorithm line.
cd "$(dirname "$0")/.."
f=module/system.prop
grep -qx 'ro.surface_flinger.supports_background_blur=1' "$f" || { echo "FAIL: missing supports_background_blur=1"; exit 1; }
grep -qx 'ro.surface_flinger.blur_disabled_by_default=0' "$f" || { echo "FAIL: missing blur_disabled_by_default=0"; exit 1; }
grep -qx 'debug.renderengine.blur_algorithm=gaussian' "$f" || { echo "FAIL: algorithm line gone"; exit 1; }
# switch lines must come before the algorithm line (read order, not correctness)
a=$(grep -n 'supports_background_blur' "$f" | cut -d: -f1)
b=$(grep -n 'blur_algorithm' "$f" | cut -d: -f1)
[ "$a" -lt "$b" ] || { echo "FAIL: switch lines not above algorithm line"; exit 1; }
echo "PASS: system.prop pins the blur switch on"
