#!/bin/sh
# Registration: LSPosed finds the module by these exact strings. A mismatch
# loads nothing and reports nothing.
set -e
cd "$(dirname "$0")/.."

INIT=androidApp/src/main/assets/xposed_init
HOOK=androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/Hook.kt

[ -f "$INIT" ] || { echo "FAIL: assets/xposed_init missing"; exit 1; }
INIT_VALUE=$(cat "$INIT")
[ "$INIT_VALUE" = "com.dxnz.wontbescamsunged.Hook" ] \
  || { echo "FAIL: xposed_init says [$INIT_VALUE], expected com.dxnz.wontbescamsunged.Hook"; exit 1; }

[ -f "$HOOK" ] || { echo "FAIL: Hook.kt missing"; exit 1; }
grep -q '^package com.dxnz.wontbescamsunged$' "$HOOK" \
  || { echo "FAIL: Hook.kt package does not match xposed_init"; exit 1; }
grep -q 'class Hook *: *IXposedHookLoadPackage' "$HOOK" \
  || { echo "FAIL: Hook does not implement IXposedHookLoadPackage"; exit 1; }

grep -q 'android:name="xposedmodule"' androidApp/src/main/AndroidManifest.xml \
  || { echo "FAIL: manifest missing xposedmodule"; exit 1; }
grep -q 'android:name="xposedscope"' androidApp/src/main/AndroidManifest.xml \
  || { echo "FAIL: manifest missing xposedscope"; exit 1; }

grep -q '<item>com.android.systemui</item>' androidApp/src/main/res/values/arrays.xml \
  || { echo "FAIL: xposed_scope does not target com.android.systemui"; exit 1; }

echo "PASS: hook registered, scoped to com.android.systemui"
