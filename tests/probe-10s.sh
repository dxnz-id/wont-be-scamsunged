#!/bin/sh
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'eksposur tidak diterapkan' "$f" || { echo "FAIL: flat-luma verdict rule missing"; exit 1; }
grep -q 'iso=$isoNow' "$f" || { echo "FAIL: ISO not logged per shot"; exit 1; }
grep -q 'ae=$aeStr' "$f" || { echo "FAIL: AE state not logged per shot"; exit 1; }

grep -q 'private const val HANYA_EKSPOSUR = true' "$f" || { echo "FAIL: exposure-only switch missing"; exit 1; }
grep -q 'if (HANYA_EKSPOSUR) 1 else' "$f" || { echo "FAIL: stageTotal not reduced to 1"; exit 1; }
grep -q 'if (!HANYA_EKSPOSUR) step("bandwidth")' "$f" || { echo "FAIL: bandwidth must be gated in exposure-only mode"; exit 1; }
