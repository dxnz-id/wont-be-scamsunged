#!/bin/sh
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'private fun beginStage' "$f" || { echo "FAIL: stage boundary missing"; exit 1; }
grep -q 'sb.substring(stageStart)' "$f" || { echo "FAIL: screen must show only the current stage"; exit 1; }
grep -q 'stageTotal' "$f" || { echo "FAIL: stage count missing"; exit 1; }
grep -q 'TAHAP ' "$f" || { echo "FAIL: stage header missing"; exit 1; }

echo "probe-stage-screens: stage framing present"
