#!/bin/sh
# Regression: step 5 decides whether a third-party app can set an exposure
# beyond the 0.1s the HAL advertises. The EXIF of a photo proves nothing —
# the app writes that field itself — so the step must read the exposure the
# HAL reports back in TotalCaptureResult and pair it with the real brightness
# of the frame. Drop either half and the log can claim "10s accepted" while
# the HAL silently clamped to 0.1s.
cd "$(dirname "$0")/.."
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'private fun testExposureAcceptance' "$f" || { echo "FAIL: exposure step missing"; exit 1; }
grep -q 'testExposureAcceptance {' "$f" || { echo "FAIL: exposure step not wired into runAll"; exit 1; }
grep -q 'result.get(CaptureResult.SENSOR_EXPOSURE_TIME)' "$f" || { echo "FAIL: does not read back what the HAL actually applied"; exit 1; }
grep -q 'DITOLAK HAL' "$f" || { echo "FAIL: rejected captures must be reported, not skipped"; exit 1; }
grep -q 'private fun meanY' "$f" || { echo "FAIL: brightness check missing"; exit 1; }

# SENSOR_EXPOSURE_TIME above the template's default frame duration is an
# invalid combination: the HAL clamps the exposure down to that duration,
# still reports the exposure the app asked for, and the frame stays dark.
# The step has to move frame duration together with the exposure.
grep -q 'CaptureRequest.SENSOR_FRAME_DURATION' "$f" || { echo "FAIL: frame duration never set — exposure gets clamped to it"; exit 1; }
grep -q 'SENSOR_INFO_FRAME_DURATION_RANGE' "$f" || { echo "FAIL: frame duration range not read, clamp target unknown"; exit 1; }

# A HAL that stays silent must not hang the run: every shot needs a deadline.
grep -q 'tidak ada callback' "$f" || { echo "FAIL: no watchdog — a silent HAL hangs the probe"; exit 1; }

# The step sits between the RAW chain and finishUp. If it dies before the
# camera opens, bandwidth and persistence must still run, or the whole run's
# results are lost when the app closes.
grep -q 'GAGAL exposure' "$f" || { echo "FAIL: failure path does not continue to finishUp"; exit 1; }
grep -q 'finishUp()' "$f" || { echo "FAIL: results are never persisted"; exit 1; }

echo "PASS: probe verifies exposure acceptance with a brightness check"
