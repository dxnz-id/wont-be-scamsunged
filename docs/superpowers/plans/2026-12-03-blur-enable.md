# Blur Enable Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the module turn background blur on at the SurfaceFlinger layer on every boot, and let the app show that switch and flip it live.

**Architecture:** A adds two `ro.surface_flinger.*` lines to the module's existing `system.prop`. KernelSU applies `system.prop` with its embedded resetprop during `post-fs-data`, which runs before `on boot` → `class_start core` starts SurfaceFlinger — so SF reads the values at startup. C reads the switch with `getprop` (no root) into `BlurStatus.blurOn`, shows it as an InfoRow, widens `applyEnabled`, and calls a new `BlurRepo.ensureBlurSwitch()` *before* `BlurRepo.apply()` so the restart picks the new value up.

**Tech Stack:** Kotlin + Jetpack Compose (Material 3); POSIX shell module; GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-12-03-blur-enable-design.md`

## Global Constraints

- Build only on GitHub Actions; never compile on the phone (no Android SDK locally).
- No `su`/root command of any kind without confirming with the user first.
- Systemless: no path under `system/`, `vendor/`, `product/`, `system_ext/`, `odm/` in the ZIP or in any shipped file — CI asserts this and fails the build.
- Release only on tags starting with `v` and containing no `-`.
- No `killall surfaceflinger` in `customize.sh`.
- Every UI control keeps a tooltip (existing `Tip` helper).
- Copy describing an SF restart must say the UI reloads like a soft reboot — never "a few seconds".
- **No test harness exists in this project and it cannot build locally.** CI is the compile gate; the systemless assertion is the only executable check and is run locally before pushing.

## Review Focus

1. **`resetprop` unreachable from the app's root shell** — expected: `ensureBlurSwitch()` returns `false`, the status line says so, and `system.prop` still fixes it at next boot (ksud loads that file itself, not via PATH).
2. **`getprop` returns empty** — expected: `blurOn` is `null` (unknown), *not* `false`, so Apply is not force-enabled and the user is not made to restart SF for nothing.
3. **`applyEnabled` widened** — expected: still disabled when the algorithm already matches *and* `blurOn != false`.
4. **SF-restart copy regressing to "a few seconds"** — expected: card subtitle and dialog both describe a soft-reboot-like reload.
5. **Systemless assertion** — expected: `system.prop` stays at ZIP root; the added lines introduce no partition path.

---

### Task 1: Module turns blur on at boot

**Files:**
- Modify: `module/system.prop`
- Create (already written, uncommitted): `docs/superpowers/specs/2026-12-03-blur-enable-design.md`

**Interfaces:**
- Produces: ZIP-root `system.prop` containing, above the existing algorithm line,
  `ro.surface_flinger.supports_background_blur=1` and `ro.surface_flinger.blur_disabled_by_default=0`.

- [ ] **Step 1: Add the two lines to `module/system.prop`**

Final content, in this order:

```
ro.surface_flinger.supports_background_blur=1
ro.surface_flinger.blur_disabled_by_default=0
debug.renderengine.blur_algorithm=gaussian
```

- [ ] **Step 2: Run the systemless assertions locally**

Run:
```bash
cd /data/data/com.termux/files/home/systemui-dump/LiveBlur
grep -rnE '(^|[^!A-Za-z0-9_])/(system|vendor|product|system_ext|odm)/' module/ \
  && echo FAIL || echo "OK: no partition paths"
cat module/system.prop
```
Expected: `OK: no partition paths`, then the three lines above.

- [ ] **Step 3: Commit**

```bash
git add module/system.prop docs/superpowers/specs/2026-12-03-blur-enable-design.md
git commit -m "Turn blur on from system.prop; document the design"
```

---

### Task 2: App shows and flips the blur switch

**Files:**
- Modify: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/RootShell.kt`
- Modify: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/BlurScreen.kt`

**Interfaces:**
- Consumes: nothing from Task 1 beyond the prop names below.
- Produces:
  - `BlurStatus.blurOn: Boolean?` — `true` = on, `false` = off, `null` = unknown.
  - `BlurRepo.ensureBlurSwitch(): Boolean` — writes both `ro.surface_flinger.*` props; `false` when `resetprop` was unavailable.
  - `BlurRepo.apply(algo: String): Boolean` — **unchanged** (setprop + restart SF).

- [ ] **Step 0: Verify `resetprop` reachability (needs Termux root)**

The design doc lists this first. From Termux it fails today — Termux ships its own `su` stub, `/data/adb` is `0700 root`, and no `su` exists on any standard path — so this step needs the user to grant Termux root in KernelSU first:

```bash
su -c 'command -v resetprop || echo NOT_IN_PATH'
```

**Do not block on this.** Step 2's `ensureBlurSwitch()` returns `false` and the status line reports it either way, so the task proceeds if the answer is `NOT_IN_PATH`; record the answer in the commit message.

- [ ] **Step 1: Add `blurOn` to `BlurStatus` and read it in `BlurRepo.load()`**

In `RootShell.kt`, add `val blurOn: Boolean?,` after `val boot: String,` in `data class BlurStatus`.

In `load()`, compute before constructing the status:

```kotlin
// "" (unset or unreadable) stays null: unknown must not read as "off".
val blurOn = RootShell.getprop("ro.surface_flinger.supports_background_blur")
    .let { if (it.isEmpty()) null else it == "1" }
```

Pass `blurOn = blurOn,` into the constructor.

- [ ] **Step 2: Add `ensureBlurSwitch()` to `BlurRepo`**

```kotlin
/**
 * ro.* rejects setprop, so this needs resetprop. Returns false when it is
 * unreachable — the module's system.prop still fixes it at the next boot.
 */
fun ensureBlurSwitch(): Boolean =
    RootShell.su(
        "resetprop ro.surface_flinger.supports_background_blur 1 && " +
            "resetprop ro.surface_flinger.blur_disabled_by_default 0"
    ).ok
```

- [ ] **Step 3: Widen `applyEnabled` and add the InfoRow in `BlurScreen.kt`**

Replace the `applyEnabled` line:

```kotlin
val applyEnabled = !busy && selected != null &&
    (selected != s?.active || s?.blurOn == false)
```

Add a fourth InfoRow after the "On next boot" one:

```kotlin
InfoRow(
    Icons.Rounded.Info,
    "Blur switch",
    when (s?.blurOn) {
        true -> "on"
        false -> "off"
        null -> "—"
    },
    tip = "Whether SurfaceFlinger renders blur at all " +
        "(ro.surface_flinger.supports_background_blur).",
)
```

- [ ] **Step 4: Call `ensureBlurSwitch()` before `apply()` in the dialog, and surface the result**

In the confirm button's `scope.launch`, before the existing `BlurRepo.apply(algo)` line:

```kotlin
val switchOk = withContext(Dispatchers.IO) { BlurRepo.ensureBlurSwitch() }
```

Then change the success branch's `message` to append a warning when it failed:

```kotlin
message = (
    if (pinned) "Applied — status refreshed"
    else "Applied live, but pinning for next boot failed"
    ) + if (switchOk) "" else " · resetprop unavailable — blur switch unchanged until next boot"
```

Add a row to the dialog's `Column`, after the "Will become" row:

```kotlin
ConfirmRow(
    "Blur switch",
    when (s?.blurOn) {
        true -> "on"
        false -> "off → on"
        null -> "—"
    },
)
```

- [ ] **Step 5: Keep the soft-reboot warning on the Apply card**

The `applyEnabled` branch of the card subtitle becomes:

```kotlin
applyEnabled ->
    "The UI reloads like a soft reboot — screen black, " +
        "back to the lock screen." +
        if (s?.blurOn == false) " Also turns the blur switch on." else ""
```

- [ ] **Step 6: Commit and let CI compile it**

```bash
git add androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/RootShell.kt \
        androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/BlurScreen.kt
git commit -m "Show the blur switch and turn it on when applying"
git push origin master
gh run watch --exit-status --interval 20   # expect: Build APK green
```
Expected: `Build APK` step succeeds. This is the only compile check available.

---

### Task 3: Docs and release

**Files:**
- Modify: `README.md`

- [ ] **Step 1: Update README**

In **Features**, extend the first bullet with the blur switch; in **Install**, add one sentence that the module also pins `ro.surface_flinger.supports_background_blur=1` so blur stays on.

- [ ] **Step 2: Push and watch CI**

```bash
git add README.md && git commit -m "Document that the module turns blur on" && git push origin master
gh run watch --exit-status --interval 20
```
Expected: green, and both systemless assertions print `OK`.

- [ ] **Step 3: Tag the release**

```bash
git tag v1.0.5 && git push origin v1.0.5
gh run watch --exit-status --interval 20
gh release view v1.0.5 --json assets --jq '.assets[].name'
```
Expected: `Create Release` succeeds and the asset is `wont-be-scamsunged.zip`.
