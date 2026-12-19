#!/bin/sh
g=probe/build.gradle.kts
t=probe/src/test/kotlin/com/dxnz/rawprobe/VerdictTest.kt
w=.github/workflows/probe.yml

test -f "$t" || { echo "FAIL: verdict unit test missing"; exit 1; }
grep -q 'junit:junit' "$g" || { echo "FAIL: junit dependency missing"; exit 1; }
grep -q 'srcDir("src/test/kotlin")' "$g" || { echo "FAIL: test source root missing"; exit 1; }
grep -q 'testDebugUnitTest' "$w" || { echo "FAIL: CI never runs the unit tests"; exit 1; }

echo "PASS: verdict unit test is wired into CI"
