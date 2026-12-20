#!/bin/sh
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'eksposur tidak diterapkan' "$f" || { echo "FAIL: flat-luma verdict rule missing"; exit 1; }
