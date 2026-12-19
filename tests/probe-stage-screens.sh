#!/bin/sh
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'private fun beginStage' "$f" || { echo "FAIL: stage boundary missing"; exit 1; }
grep -q 'sb.substring(stageStart)' "$f" || { echo "FAIL: screen must show only the current stage"; exit 1; }
grep -q 'stageTotal' "$f" || { echo "FAIL: stage count missing"; exit 1; }
grep -q 'TAHAP ' "$f" || { echo "FAIL: stage header missing"; exit 1; }

grep -q 'verdictOf(sb.toString())' "$f" || { echo "FAIL: final verdict not computed from the whole log"; exit 1; }
grep -q 'removeCallbacksAndMessages(null)' "$f" || { echo "FAIL: pending stage callbacks not cleared before a re-run"; exit 1; }
grep -q 'sb.setLength(0)' "$f" || { echo "FAIL: log not cleared — run 2 would append to run 1"; exit 1; }
grep -q 'normalEnd' "$f" || { echo "FAIL: Ulangi must be gated on a normal completion"; exit 1; }
grep -q 'if (!started || persisted) return' "$f" || { echo "FAIL: onStop guard changed"; exit 1; }

grep -q 'private fun thumbOf' "$f" || { echo "FAIL: thumbnail extraction missing"; exit 1; }
grep -q 'thumbTried' "$f" || { echo "FAIL: one-shot guard missing — sampling every frame would starve the queue"; exit 1; }
grep -q 'img?.close()' "$f" || { echo "FAIL: image not closed in finally — buffer leak"; exit 1; }
grep -q 'import androidx.compose.ui.graphics.asImageBitmap' "$f" || { echo "FAIL: thumbnail never rendered — asImageBitmap not imported"; exit 1; }

echo "PASS: probe stage screens and verdict wiring present"
