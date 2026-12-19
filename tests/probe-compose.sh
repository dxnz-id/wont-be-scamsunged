#!/bin/sh
g=probe/build.gradle.kts
m=probe/src/main/AndroidManifest.xml
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'compose = true' "$g" || { echo "FAIL: compose build feature missing"; exit 1; }
grep -q 'kotlinCompilerExtensionVersion = "1.5.10"' "$g" || { echo "FAIL: compose compiler version must match androidApp (Kotlin 1.9.22)"; exit 1; }
grep -q 'androidx.compose:compose-bom:2024.02.02' "$g" || { echo "FAIL: compose BOM must match androidApp"; exit 1; }
grep -q 'androidx.activity:activity-compose:1.8.2' "$g" || { echo "FAIL: activity-compose missing"; exit 1; }
grep -q 'srcDir("src/test/kotlin")' "$g" || { echo "FAIL: Kotlin test source root not registered — unit tests would silently not run"; exit 1; }
grep -q 'libs\.' "$g" && { echo "FAIL: probe has no version catalog; use explicit coordinates"; exit 1; }
grep -q 'Theme.Material.Light.NoActionBar' "$m" || { echo "FAIL: Compose needs a no-action-bar theme"; exit 1; }
grep -q 'ComponentActivity' "$f" || { echo "FAIL: not a ComponentActivity"; exit 1; }
grep -q 'setContent' "$f" || { echo "FAIL: setContent missing"; exit 1; }
grep -q 'material3.MaterialTheme' "$f" || { echo "FAIL: MaterialTheme missing"; exit 1; }

echo "PASS: probe wired for Compose + Material 3"
