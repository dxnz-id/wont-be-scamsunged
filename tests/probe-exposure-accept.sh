#!/bin/sh
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'private fun testExposureAcceptance' "$f" || { echo "FAIL: exposure step missing"; exit 1; }
grep -q 'testExposureAcceptance {' "$f" || { echo "FAIL: exposure step not wired into runAll"; exit 1; }
grep -q 'result.get(CaptureResult.SENSOR_EXPOSURE_TIME)' "$f" || { echo "FAIL: does not read back what the HAL actually applied"; exit 1; }
grep -q 'DITOLAK HAL' "$f" || { echo "FAIL: rejected captures must be reported, not skipped"; exit 1; }
grep -q 'private fun meanY' "$f" || { echo "FAIL: brightness check missing"; exit 1; }

grep -q 'CaptureRequest.SENSOR_FRAME_DURATION' "$f" || { echo "FAIL: frame duration never set — exposure gets clamped to it"; exit 1; }
grep -q 'SENSOR_INFO_MAX_FRAME_DURATION' "$f" || { echo "FAIL: frame duration ceiling not read, clamp target unknown"; exit 1; }
grep -q 'getOutputMinFrameDuration' "$f" || { echo "FAIL: frame duration floor not read"; exit 1; }
grep -q 'SENSOR_FRAME_DURATION, want' "$f" || { echo "FAIL: frame duration still capped below the requested exposure"; exit 1; }

grep -q 'tidak ada callback' "$f" || { echo "FAIL: no watchdog — a silent HAL hangs the probe"; exit 1; }

grep -q 'GAGAL exposure' "$f" || { echo "FAIL: failure path does not continue to finishUp"; exit 1; }
grep -q 'finishUp()' "$f" || { echo "FAIL: results are never persisted"; exit 1; }

echo "PASS: probe verifies exposure acceptance with a brightness check"
