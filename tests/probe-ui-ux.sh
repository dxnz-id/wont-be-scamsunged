#!/bin/sh
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'private val camInfo' "$f" || { echo "FAIL: camInfo state missing"; exit 1; }
grep -q 'private fun setCamInfo' "$f" || { echo "FAIL: setCamInfo guard missing — per-frame recomposition"; exit 1; }
grep -q 'private fun camFields' "$f" || { echo "FAIL: camFields missing"; exit 1; }
grep -q 'result.get(CaptureResult.SENSOR_SENSITIVITY)' "$f" || { echo "FAIL: ISO not read back"; exit 1; }
grep -q 'result.get(CaptureResult.COLOR_CORRECTION_GAINS)' "$f" || { echo "FAIL: WB gains not read back"; exit 1; }
grep -q 'result.get(CaptureResult.LENS_FOCUS_DISTANCE)' "$f" || { echo "FAIL: focus not read back"; exit 1; }
grep -q 'constMap(CameraMetadata::class.java, "CONTROL_AE_STATE_")' "$f" || { echo "FAIL: AE state name missing"; exit 1; }
grep -q 'if (halFrames == 0)' "$f" || { echo "FAIL: settings must be read once, not per frame"; exit 1; }
grep -q 'fun shutterStr' "$f" || { echo "FAIL: shutter humanizer missing"; exit 1; }
grep -q 'camInfo.value = emptyList()' "$f" || { echo "FAIL: camInfo not reset per stage"; exit 1; }

grep -q 'headlineSmall' "$f" || { echo "FAIL: stage header not prominent"; exit 1; }
grep -q 'labelLarge' "$f" || { echo "FAIL: timer style missing"; exit 1; }
grep -q 'CircleShape' "$f" || { echo "FAIL: stage map missing"; exit 1; }
grep -q 'horizontalScroll' "$f" || { echo "FAIL: stage map must not overflow"; exit 1; }

grep -q 'aspectRatio(4f/3f)' "$f" || { echo "FAIL: thumbnail unconstrained"; exit 1; }
grep -q 'ContentScale.CenterCrop' "$f" || { echo "FAIL: thumbnail not cropped"; exit 1; }
grep -q 'fun SettingsCard' "$f" || { echo "FAIL: settings panel missing"; exit 1; }
grep -q 'surfaceContainer' "$f" || { echo "FAIL: settings panel not tonal"; exit 1; }
grep -q 'camInfo.value.isNotEmpty()' "$f" || { echo "FAIL: panel must hide when no settings"; exit 1; }

grep -q 'headlineMedium' "$f" || { echo "FAIL: verdict not prominent"; exit 1; }
grep -q 'FilledTonalButton' "$f" || { echo "FAIL: redo button not restyled"; exit 1; }
grep -q 'errorContainer' "$f" || { echo "FAIL: verdict has no failure color"; exit 1; }
grep -q 'secondaryContainer' "$f" || { echo "FAIL: verdict banner colors missing"; exit 1; }
grep -q 'CardDefaults.cardColors' "$f" || { echo "FAIL: verdict banner colors missing"; exit 1; }

grep -q 'import androidx.compose.ui.Alignment' "$f" || { echo "FAIL: Alignment import missing — StageMap will not compile"; exit 1; }
grep -q 'import androidx.compose.foundation.layout.fillMaxWidth' "$f" || { echo "FAIL: fillMaxWidth import missing"; exit 1; }

echo "PASS: probe UI structure present"
