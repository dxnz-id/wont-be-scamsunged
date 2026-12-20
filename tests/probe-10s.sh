#!/bin/sh
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'eksposur tidak diterapkan' "$f" || { echo "FAIL: flat-luma verdict rule missing"; exit 1; }
grep -q 'iso=$isoNow' "$f" || { echo "FAIL: ISO not logged per shot"; exit 1; }
grep -q 'ae=$aeStr' "$f" || { echo "FAIL: AE state not logged per shot"; exit 1; }
