#!/bin/sh
# Xposed wiring. LSPosed fails silently on every condition checked here, so
# each is asserted rather than trusted.
set -e
cd "$(dirname "$0")/.."

STUBS=stubs/de/robv/android/xposed
for f in IXposedHookLoadPackage.java XC_MethodHook.java XposedHelpers.java callbacks/XC_LoadPackage.java; do
  [ -f "$STUBS/$f" ] || { echo "FAIL: missing stub $STUBS/$f"; exit 1; }
done

# compileOnly, never implementation: implementation would dex the stubs and
# LSPosed rejects the module for shadowing the real API. Kotlin DSL: parens.
grep -q 'compileOnly(files("$rootDir/build/stubs.jar"))' androidApp/build.gradle.kts \
  || { echo "FAIL: stubs.jar is not compileOnly"; exit 1; }
if grep -q 'implementation(files("$rootDir/build/stubs.jar"))' androidApp/build.gradle.kts; then
  echo "FAIL: stubs.jar is implementation — it would be dexed"; exit 1
fi

# CI must build the jar, and must build it before the compile that needs it.
STUB_LINE=$(grep -n 'jar cf build/stubs.jar' .github/workflows/build.yml | cut -d: -f1)
BUILD_LINE=$(grep -n 'name: Build APK' .github/workflows/build.yml | cut -d: -f1)
[ -n "$STUB_LINE" ] || { echo "FAIL: CI does not build stubs.jar"; exit 1; }
[ -n "$BUILD_LINE" ] || { echo "FAIL: CI has no Build APK step"; exit 1; }
[ "$STUB_LINE" -lt "$BUILD_LINE" ] \
  || { echo "FAIL: stubs.jar is built after the compile that needs it"; exit 1; }

echo "PASS: Xposed stubs wired compile-only and built before the compile"
