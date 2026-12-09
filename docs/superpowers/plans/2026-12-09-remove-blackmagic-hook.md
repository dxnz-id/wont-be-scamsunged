# Remove Blackmagic Camera Hook Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove every line of the Blackmagic Camera hook so the module returns to its documented purpose — the SurfaceFlinger blur control panel.

**Architecture:** One coherent feature is deleted across five files: the hook registrations and their wiring in `Hook.kt`, the whole GL conversion file, one LSPosed scope entry, the test asserts that pin the deleted code, and the README sections that describe it. The Samsung side (`hookFloatingFeature`, `forceCoreRuneFlag`) is untouched.

**Tech Stack:** Kotlin (LSPosed/Xposed module), shell tests, GitHub Actions CI.

**Spec:** The approach decision lives in this document's Approaches section; it was agreed in conversation on 2026-12-09 before this plan was written.

## Approaches

- **A (chosen): remove everything Blackmagic.** ~1.350 lines gone; `Hook.kt` drops from 1.091 to ~270. The module loses the sRGB/P3 D65 record conversion, which works but was never the goal.
- **B (rejected): revert `MENU_PROFILE_FIELDS` to `w,x,y`.** Five lines, keeps the working SDR conversion, but leaves 75% of `Hook.kt` pinned to Blackmagic 3.5.1.0044 through seven `shortcut:` comments. Any app update renames the obfuscated symbols and the whole path dies; re-deriving them from the dex already cost a tool that is blind ~27% of the time.

A was chosen because the feature that remained under B (tagging a clip sRGB correctly) was never what this work was for, and its upkeep cost never stops.

## Global Constraints

- Build only on GitHub Actions; never compile on the phone.
- CI runs `tests/*.sh` before compile; a red test stops the build.
- Work on `master` in `~/systemui-dump/LiveBlur`; no worktree.
- Failure contract (hard): any hook that fails must fail closed. This plan removes hooks rather than adding them, so the contract is satisfied by not leaving half-removed code behind.
- Writes only inside the repo, `$PREFIX/tmp/opencode/`, and `/sdcard/Download/`.

## Review Focus

These are the conditions most likely to break, and the check that pins each:

1. **A deleted helper is still used by the Samsung side.** `readField`, `readFieldOrNull`, `isPick`, `pickName`, `keyName` are named for the Blackmagic paths, but `forceViaUnsafe` and `hookFloatingFeature` share the file. Deleting one they call fails the compile — CI catches it, but the fix must be to *keep* the helper, not to delete its caller. Pinned by: CI `Build probe APK`/module build succeeding.
2. **A dangling reference survives in a test or the scope list.** `tests/hook-registration.sh` greps for strings this plan deletes, and `SCOPED_PACKAGES` must mirror `arrays.xml` entry for entry. Pinned by: `sh tests/*.sh` → 7/7 PASS.
3. **An import still needed by remaining code is removed.** `Log` and `Field` are shared; the other 14 are not. Pinned by: CI compile.
4. **A leftover Blackmagic reference hides in a comment, test message, or README sentence.** The build would still be green. Pinned by: the grep in Step 7 and the independent subagent sweep requested after implementation.
5. **`RecordInterpose.kt` is deleted while `Hook.kt` still calls it.** These must land in the same commit. Pinned by: CI compile.

---

### Task 1: Remove the Blackmagic hook

**Files:**
- Modify: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/Hook.kt`
- Delete: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/RecordInterpose.kt`
- Modify: `androidApp/src/main/res/values/arrays.xml`
- Modify: `tests/hook-registration.sh`
- Modify: `tests/probe-no-getkeys.sh`
- Modify: `README.md`

**Interfaces:**
- Consumes: nothing — this task only removes.
- Produces: a `Hook.kt` whose remaining public surface is `handleLoadPackage` plus the Samsung helpers. Nothing later depends on it.

- [ ] **Step 1: Remove the Blackmagic constants from `Hook.kt`**

Delete the block from the `BLACKMAGIC_PACKAGE` comment through `COLOR_TRANSFER_KEY` (roughly L45–115). `FLAG_CANDIDATES` and `CORE_RUNE` stay.

- [ ] **Step 2: Remove `BLACKMAGIC_PACKAGE` from `SCOPED_PACKAGES`**

The set keeps `com.android.systemui`, `com.sec.android.app.launcher`, `com.sec.android.app.camera`, in that order, matching `arrays.xml`.

- [ ] **Step 3: Remove the package gate from `handleLoadPackage`**

Delete the `if (lpparam.packageName == BLACKMAGIC_PACKAGE) { ... return }` block. The method keeps its `Log.i` first line, the `SCOPED_PACKAGES` filter, `hookFloatingFeature`, and the `FLAG_CANDIDATES` loop.

- [ ] **Step 4: Delete the 21 Blackmagic functions**

`hookCameraCharacteristics`, `hookProfileAccessors`, `hookColorSpaceMenu`, `hookColorSpaceSelection`, `hookEncoderColorTransfer`, `profileOfEncoderConfig`, `hookSessionColorSpace`, `interposeBeforeSessionParameters`, `interposeAfterSessionParameters`, `wrapStateCallback`, `disableAndRelease`, `logSkip`, `findRecordSurface`, `readFieldOrNull`, `isPick`, `pickName`, `cameraKeyCallback`, `readField`, `keyName`, `fabricate`, `colorSpaceProfiles`.

Before deleting `readField`, `readFieldOrNull`, `isPick`, `pickName`, `keyName`: confirm with a search that `forceViaUnsafe` and `hookFloatingFeature` do not call them. If any is called from the Samsung side, keep that one.

- [ ] **Step 5: Delete `RecordInterpose.kt`**

Same commit as Step 4 — `Hook.kt` references `RecordInterpose.releaseDirect()` and `RecordInterpose.disabled`.

- [ ] **Step 6: Remove the scope item from `arrays.xml`**

Drop `<item>com.blackmagicdesign.android.blackmagiccam</item>` and the comment above it that explains the Blackmagic Camera keys.

- [ ] **Step 7: Trim the tests**

In `tests/hook-registration.sh`, delete every assert that greps for Blackmagic, `ColorSpace`, `availableColorSpaces`, `MENU_PROFILE_FIELDS`, `interpose`, `uMode`, or `RecordInterpose` (roughly L71–168), and rewrite the final PASS line so it no longer names Blackmagic Camera.

In `tests/probe-no-getkeys.sh`, rewrite the L7 comment: it currently cites "the hook's availableColorSpaces" as a source of evidence, and that hook is now gone. The conclusion stands — the values were measured — so the comment should cite the device capability read instead.

- [ ] **Step 8: Trim `README.md`**

Remove: the Blackmagic mention in the LSPosed scope sentence (L38) and the clause about fabricating Camera2 keys; the Blackmagic `loaded in` line (L46); the two table rows for "Blackmagic Camera color-space menu" and "Record output interposition" (L59–60); the whole "Record behavior" section (L62–68).

- [ ] **Step 9: Verify no leftovers in code**

Run:
```bash
grep -rni 'blackmagic\|interpose\|RecordInterpose\|ColorSpaceProfile\|MENU_PROFILE' \
  androidApp tests module probe *.kts *.md 2>/dev/null | grep -v README.md
```
Expected: no hits outside `README.md` (checked separately in Step 10) — anything left is a miss.

- [ ] **Step 10: Verify the tests and the README**

Run:
```bash
for t in tests/*.sh; do printf '%-40s' "$t"; sh "$t" >/dev/null 2>&1 && echo PASS || echo FAIL; done
grep -ni 'blackmagic\|interpose' README.md
```
Expected: 7/7 PASS; README grep returns nothing.

- [ ] **Step 11: Commit**

One commit covering `Hook.kt`, the deleted `RecordInterpose.kt`, `arrays.xml`, both tests, and `README.md`. Splitting them leaves an intermediate state where the tests fail.

```bash
git add -A androidApp tests README.md
git commit -m "Remove the Blackmagic Camera hook"
git push origin master
```

- [ ] **Step 12: Wait for CI**

Expected: `Run shell tests`, build, sign, and upload all green.

## Post-implementation verification

After the branch is green, dispatch a fresh subagent to independently confirm nothing remains. It must search the working tree — not this plan — and report what it finds, including hits in `docs/` and `.superpowers/`, which are historical records and are expected to remain. The report is the deliverable; it does not change code.
