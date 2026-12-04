# LSPosed Hooking (Option B) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make background blur actually render by reviving LiveBlur's LSPosed hook inside the existing companion app, so our one ZIP installs an APK that is both the settings app and the Xposed module.

**Architecture:** Restore the compile-only Xposed API stubs and their CI build step, add one Kotlin `IXposedHookLoadPackage` class scoped to `com.android.systemui` that hooks `SemFloatingFeature.getBoolean` and force-writes the CoreRune blur flags via reflection then `Unsafe`, register it through `assets/xposed_init` + manifest metadata + a scope array, document the three-ZIP install, and release `v1.1.0`.

**Tech Stack:** Kotlin + Compose (existing app), Java compile-only stubs, GitHub Actions, KernelSU module ZIP, LSPosed loaded via Zygisk Next.

**Spec:** `docs/superpowers/specs/2026-12-04-lsposed-hooking-design.md` — the plan argues from the spec, so the spec travels with it; executors read both.

## Global Constraints

- Build only on GitHub Actions. Never compile on the phone — no Android SDK, no local Gradle.
- `settings.gradle.kts` sets `RepositoriesMode.FAIL_ON_PROJECT_REPOS`: no new Maven repository may be added. Xposed API comes from local stub sources only.
- Stubs must never be packaged into `classes.dex` — they would shadow the real API and LSPosed rejects the module. `compileOnly` is mandatory; `implementation` for `stubs.jar` is a defect.
- A signature mismatch in the stubs causes `NoSuchMethodError` at dex resolution. Stubs are restored verbatim from git history, never rewritten.
- Release only on tags starting with `v` and containing no `-`. This release is `v1.1.0`.
- No `su`/root command without confirming with the human first. `killall surfaceflinger` only after explicit confirmation, and never in `module/customize.sh`.
- Distribution stays one ZIP of ours. Zygisk Next and LSPosed are separate ZIPs the human installs; they are never bundled or downloaded by `customize.sh`.
- The module must stay systemless: no `/system`, `/vendor`, `/product`, `/system_ext`, `/odm` paths in the ZIP or in any shipped file (CI already asserts this).
- Release notes and README are in English, with no mention of `cameraserver`.

## Review Focus

The spec is a vision document; these are the inputs and conditions it implies that no task's tests exercise, each most likely to bite a person first, each pinned to the task that owns the code.

1. **`assets/xposed_init` names a class that does not exist or is in the wrong package** → LSPosed silently loads nothing and the user sees no error anywhere. Pinned in Task 2 by `tests/hook-registration.sh`, which asserts the file's exact content equals `com.dxnz.wontbescamsunged.Hook` and that `Hook.kt` declares `class Hook : IXposedHookLoadPackage`.
2. **Stubs end up in `classes.dex`** → LSPosed rejects the module for shadowing the real API, again silently. Pinned in Task 1 by `tests/xposed-wiring.sh`, which requires `compileOnly(files("$rootDir/build/stubs.jar"))` and fails if `implementation(files("$rootDir/build/stubs.jar"))` appears anywhere.
3. **Scope missing or wrong** → the module installs and enables but is never applied to SystemUI, so nothing hooks. Pinned in Task 2 by `tests/hook-registration.sh`, which asserts `res/values/arrays.xml` contains `<item>com.android.systemui</item>` and the manifest declares `xposedscope` pointing at `@array/xposed_scope`.
4. **The framework never loads our module** — the spec's chosen LSPosed source ships self-described "extremely unstable" CI builds, so a failure here is ambiguous between our module and their framework. Pinned in Task 2 as a device verification step whose first required line is the hook's own `loaded in com.android.systemui`: if that line is absent, the framework did not load us, and that must be reported as the blocking result rather than as a hook defect.
5. **No candidate CoreRune field exists on this build, or `Unsafe` cannot write the `static final`** → the hook runs, logs, and blur still does not render. Pinned in Task 2 as a device verification step requiring at least one `forced <NAME> -> true` line; its absence is the specified trigger to pivot to approach A (overlay `floating_feature.xml`), not a reason to ship and hope.

---

### Task 1: Compile-only Xposed API stubs

**Files:**
- Create: `stubs/de/robv/android/xposed/IXposedHookLoadPackage.java`
- Create: `stubs/de/robv/android/xposed/XC_MethodHook.java`
- Create: `stubs/de/robv/android/xposed/XposedHelpers.java`
- Create: `stubs/de/robv/android/xposed/callbacks/XC_LoadPackage.java`
- Create: `tests/xposed-wiring.sh`
- Modify: `androidApp/build.gradle.kts` (the `dependencies` block)
- Modify: `.github/workflows/build.yml` (new step, placed after `Run shell tests` and before `Build APK`)

**Interfaces:**
- Consumes: nothing.
- Produces: `build/stubs.jar` on CI, and the classpath contract `compileOnly(files("$rootDir/build/stubs.jar"))` that Task 2's `Hook.kt` compiles against. Task 2 relies on `de.robv.android.xposed.IXposedHookLoadPackage`, `XC_MethodHook`, `XposedHelpers.findAndHookMethod(String, ClassLoader, String, Object...)` and `callbacks.XC_LoadPackage.LoadPackageParam` all being resolvable at compile time.

- [ ] **Step 1: Write the failing test**

Create `tests/xposed-wiring.sh`:

```sh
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `sh tests/xposed-wiring.sh`
Expected: FAIL with `missing stub stubs/de/robv/android/xposed/IXposedHookLoadPackage.java`, exit 1.

- [ ] **Step 3: Restore the four stub files verbatim from git history**

```bash
mkdir -p stubs/de/robv/android/xposed/callbacks
for f in IXposedHookLoadPackage XC_MethodHook XposedHelpers; do
  git show 7b88095^:stubs/de/robv/android/xposed/$f.java > stubs/de/robv/android/xposed/$f.java
done
git show 7b88095^:stubs/de/robv/android/xposed/callbacks/XC_LoadPackage.java \
  > stubs/de/robv/android/xposed/callbacks/XC_LoadPackage.java
```

Do not retype them: the return type of `findAndHookMethod` must match the runtime framework exactly or dex resolution throws `NoSuchMethodError`.

- [ ] **Step 4: Add the compile-only dependency**

In `androidApp/build.gradle.kts`, inside the existing `dependencies { ... }` block, add:

```gradle
    // Xposed API stubs for compile time only — must NOT be packaged into
    // classes.dex, otherwise they shadow the real API and LSPosed rejects
    // the module.
    compileOnly(files("$rootDir/build/stubs.jar"))
```

- [ ] **Step 5: Add the CI step that builds the jar**

In `.github/workflows/build.yml`, between `Run shell tests` and `Build APK`:

```yaml
      # Xposed API stubs, compile only. The APK must not contain these classes.
      - name: Compile Xposed API stubs (compile-only)
        run: |
          mkdir -p build/stub-classes
          javac --release 11 -d build/stub-classes $(find stubs -name '*.java')
          jar cf build/stubs.jar -C build/stub-classes .
```

- [ ] **Step 6: Run test to verify it passes**

Run: `sh tests/xposed-wiring.sh`
Expected: `PASS: Xposed stubs wired compile-only and built before the compile`, exit 0.

- [ ] **Step 7: Commit, push, and watch CI**

```bash
git add stubs/ tests/xposed-wiring.sh androidApp/build.gradle.kts .github/workflows/build.yml \
        docs/superpowers/specs/2026-12-04-lsposed-hooking-design.md \
        docs/superpowers/plans/2026-12-04-lsposed-hooking.md
git commit -m "Restore compile-only Xposed API stubs for the hook"
git push origin master
gh run watch --exit-status --interval 20
```

Expected: `Run shell tests` green (both this test and the two from v1.0.6) and `Build APK` green — the green build is the proof the stubs resolve and the APK still assembles.

---

### Task 2: The hook and its registration

**Files:**
- Create: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/Hook.kt`
- Create: `androidApp/src/main/assets/xposed_init`
- Create: `androidApp/src/main/res/values/arrays.xml`
- Create: `tests/hook-registration.sh`
- Modify: `androidApp/src/main/AndroidManifest.xml`

**Interfaces:**
- Consumes: the stub classpath from Task 1 (`compileOnly(files("$rootDir/build/stubs.jar"))`).
- Produces: the class `com.dxnz.wontbescamsunged.Hook` implementing `IXposedHookLoadPackage`, which Task 3's README names for logcat verification and whose presence inside `app.apk` Task 3 asserts on the released asset.

- [ ] **Step 1: Write the failing test**

Create `tests/hook-registration.sh`:

```sh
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `sh tests/hook-registration.sh`
Expected: FAIL with `assets/xposed_init missing`, exit 1.

- [ ] **Step 3: Implement `class Hook : IXposedHookLoadPackage` in `Hook.kt`**

Package `com.dxnz.wontbescamsunged`, one class, no other top-level declarations. Exact names and values the spec pins:

```kotlin
private const val TAG = "WontBeScamsunged"
private const val TARGET_CLASS = "com.samsung.android.feature.SemFloatingFeature"
private const val KEY_MATCH = "3D_SURFACE_TRANSITION_FLAG"
private const val CORE_RUNE = "com.samsung.android.rune.CoreRune"
private val FLAG_CANDIDATES = listOf(
    "CROSS_WINDOW_BLUR_SUPPORTED",
    "GPU_BLUR_SUPPORTED",
    "WINDOW_BLUR_SUPPORTED",
    "FW_WINDOW_BLUR_SUPPORTED",
    "FW_STACKED_BLUR_SUPPORTED",
)
```

Override signature: `override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam): Unit`.

Body, three parts:

1. Return immediately unless `lpparam.packageName == "com.android.systemui"`, after logging `loaded in $packageName` under `TAG` — this is the line Review Focus 4 requires as proof the framework loaded us.
2. Hook `TARGET_CLASS.getBoolean(String)` with `XposedHelpers.findAndHookMethod`, returning `true` when the argument contains `KEY_MATCH`. Log `intercept <key> -> true`.
3. Force each name in `FLAG_CANDIDATES` on `CORE_RUNE`: reflection first (`setAccessible` + `setBoolean(null, true)`), then `sun.misc.Unsafe` (`objectFieldOffset` + `putBoolean`) for `static final` fields that refuse the write. Log one line per candidate: `found <NAME>`, `forced <NAME> -> <value>`, or `<NAME> not found`. Never swallow an exception — log it with its throwable.

For the reflection/Unsafe mechanics, mirror `git show 7b88095^:app/src/main/java/com/liveblur/Hook.java` rather than inventing them; that file is the proven pattern and differs from what is wanted here only in language, class name, and the flag list above.

- [ ] **Step 4: Create the registration files**

`androidApp/src/main/assets/xposed_init` — one line, no trailing commentary:

```
com.dxnz.wontbescamsunged.Hook
```

`androidApp/src/main/res/values/arrays.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string-array name="xposed_scope">
        <item>com.android.systemui</item>
    </string-array>
</resources>
```

`androidApp/src/main/AndroidManifest.xml` — inside `<application>`, alongside the existing `<activity>`:

```xml
        <meta-data android:name="xposedmodule" android:value="true" />
        <meta-data android:name="xposeddescription"
            android:value="Enables Samsung window blur in SystemUI" />
        <meta-data android:name="xposedminversion" android:value="93" />
        <meta-data android:name="xposedscope" android:resource="@array/xposed_scope" />
```

- [ ] **Step 5: Run test to verify it passes**

Run: `sh tests/hook-registration.sh`
Expected: `PASS: hook registered, scoped to com.android.systemui`, exit 0.

- [ ] **Step 6: Commit, push, and watch CI**

```bash
git add androidApp/src/main tests/hook-registration.sh
git commit -m "Hook SystemUI to enable Samsung window blur"
git push origin master
gh run watch --exit-status --interval 20
```

Expected: all three shell tests green, `Build APK` green.

- [ ] **Step 7: Device verification — requires the human's setup first**

Prerequisite the human performs: install Zygisk Next, then LSPosed (from `@LSPosedArchives`), then this module's APK, then enable the module in LSPosed manager with scope `com.android.systemui`, then reboot. If LSPosed's manager does not list our module, stop and report that as the blocking result — nothing downstream can be tested, and per Review Focus 4 it is a framework problem, not a hook defect.

After reboot:

```bash
adb logcat -d | grep WontBeScamsunged
```

Expected, in order:
- `loaded in com.android.systemui` — without this, the framework did not load us (Review Focus 4).
- `intercept 3D_SURFACE_TRANSITION_FLAG -> true` — mechanism 1 fired.
- at least one `forced <NAME> -> true` — Review Focus 5's requirement.

If `loaded in` is present but every candidate reports `not found` or the write does not stick, blur will not render: that is the specified trigger to pivot to approach A (overlay `/system/etc/floating_feature.xml`), recorded in the spec's "If the first attempt fails" section. Report it; do not tag a release.

Only when blur visibly renders, proceed to Task 3.

---

### Task 3: Documentation and release

**Files:**
- Modify: `README.md`

**Interfaces:**
- Consumes: `com.dxnz.wontbescamsunged.Hook` and `TAG = "WontBeScamsunged"` from Task 2, and the verified behavior from Task 2 Step 7.
- Produces: release `v1.1.0` carrying `app.apk` that contains `assets/xposed_init`.

- [ ] **Step 1: Add the install section to README**

Insert after the existing Install section, titled **Hooking (required for blur on One UI)**, in English, covering exactly:

- Why: `system.prop` turns the switch on, but Samsung's own gate lives inside the SystemUI process and needs a hook.
- The three ZIPs in order, each installed through the KernelSU manager: Zygisk Next → LSPosed → `wont-be-scamsunged.zip`. State plainly that the first two are other projects' modules and are not bundled in ours.
- Alternative provider: ReZygisk, the open-source Zygisk implementation, if Zygisk Next misbehaves — one line, so there is a next step rather than a dead end.
- LSPosed source: `@LSPosedArchives`, the official CI-builds channel, and quote its own warning that CI builds are unstable and debug builds carry telemetry — the reader must know what they are installing.
- One-time setup: LSPosed manager → enable **Won't be Scamsunged** → scope `com.android.systemui` → reboot.
- Verification: `adb logcat -d | grep WontBeScamsunged` must show `loaded in com.android.systemui`; the hook's other lines report which flags were forced.
- Failure path: if `loaded in` is absent the framework did not load the module; if it is present but no flag was forced, this One UI build needs an updated flag list and blur will stay off.

Do not mention `cameraserver`. Do not claim blur is guaranteed.

- [ ] **Step 2: Commit, push, and watch CI**

```bash
git add README.md
git commit -m "Document the three-ZIP hooking setup"
git push origin master
gh run watch --exit-status --interval 20
```

Expected: green.

- [ ] **Step 3: Tag the release**

```bash
git tag v1.1.0
git push origin v1.1.0
gh run watch --exit-status --interval 20
```

Expected: `Build APK`, `Package systemless module ZIP`, and `Create Release` all green.

- [ ] **Step 4: Verify the released asset carries the module registration**

```bash
gh release download v1.1.0 -R dxnz-id/wont-be-scamsunged -p 'wont-be-scamsunged.zip' -O /data/data/com.termux/files/usr/tmp/opencode/art/rel.zip
cd /data/data/com.termux/files/usr/tmp/opencode/art
unzip -p rel.zip module.prop | grep -E '^version=1\.1\.0$'
unzip -p rel.zip app.apk > app.apk
unzip -p app.apk assets/xposed_init
```

Expected: `version=1.1.0`, and the `xposed_init` line prints `com.dxnz.wontbescamsunged.Hook` — proof the shipped APK, not just the source tree, carries the registration.
