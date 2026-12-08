#!/bin/sh
# Regression: CameraCharacteristics.getKeys() (Kotlin `ch.keys`) throws
# "IllegalArgumentException: sizes was empty" on SM-A356E / Android 16 — it
# walks MandatoryStreamCombination internally and one combination is empty,
# which force-closed the probe the moment it opened. Do not call it. Both
# values it would have printed are already known from device_camera_info
# (dynamicRangeProfiles=STANDARD) and from the hook's availableColorSpaces
# log, so skipping it costs no data.
cd "$(dirname "$0")/.."
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

# Kotlin writes property access as `ch.keys` with no parentheses, so the
# pattern must match `.keys` itself, not just `getKeys(`. Nothing else in
# this file legitimately touches `.keys`, so a blanket ban is safe.
if grep -vE '^[[:space:]]*//' "$f" | grep -qE '\.keys([^A-Za-z0-9_]|$)|getKeys[[:space:]]*\('; then
  echo "FAIL: probe calls getKeys()/ch.keys — force-closes on this device"
  exit 1
fi

# One failing test must not take the others down with it.
grep -q 'step("codecs")' "$f" || { echo "FAIL: per-test step() guard missing"; exit 1; }
grep -q 'GAGAL $label' "$f" || { echo "FAIL: step() must report which test failed"; exit 1; }

echo "PASS: probe avoids getKeys() and isolates each test"
