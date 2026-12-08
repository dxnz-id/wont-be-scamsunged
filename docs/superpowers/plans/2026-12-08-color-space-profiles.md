# ColorSpaceProfile Menu Expansion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Expose all 11 of Blackmagic Camera's own `ColorSpaceProfile` entries in the injected color-space menu instead of the current 3, so the app's own HDR profiles become selectable natively.

**Architecture:** One list constant (`MENU_PROFILE_FIELDS`) feeds the only place the module replaces the menu list. Everything downstream of a pick already degrades to the direct Rec.709 path for values it does not recognise, so no other code changes: the interpose `when` falls to `else -> releaseDirect()`, the `color-transfer` rewrite is gated on `=== srgb`, and the `p0` guard only ever holds Rec.709 writes.

**Tech Stack:** Kotlin (Android, LSPosed/Xposed API), POSIX shell tests, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-12-08-color-space-profiles-design.md`

## Global Constraints

- **Failure contract:** every failure path degrades to Rec.709 direct — never a black or broken recording; hooks fail closed.
- Build only on GitHub Actions; never compile on the phone. CI runs `tests/*.sh` before the compile step.
- `versionCode` stays 1; branch builds set `module.prop` versionCode = run number.
- Release only on tags starting with `v` containing no `-`; release notes in English, no `cameraserver` mention.
- Writes only inside `~/systemui-dump/LiveBlur`, `$PREFIX/tmp/opencode/art/`, `/sdcard/Download/`. Everything else read-only.
- `su` requires per-invocation approval; no standing permission.
- Obfuscated names pin to Blackmagic 3.5.1.0044; after an app update they are re-derived from the dex (existing convention, see the `shortcut:` comments in `Hook.kt`).
- **Do not touch camera fabrication:** `longArrayOf(0L, 7L)` in `colorSpaceProfiles()` and `DynamicRangeProfiles(LongArray(0))` stay exactly as they are. Adding ids is approach B, rejected in the spec.
- Reply in Indonesian; ponytail full level.

## Review Focus

1. **The menu silently shows fewer than 11 entries** because one obfuscated field name is wrong — the hook still matches and nothing logs an error. Pinned by Task 1's exact-literal assertion on `MENU_PROFILE_FIELDS`, and by Task 3's check that the `menu color spaces` log line names all 11 constants.
2. **Session setup reverts a fresh pick back to Rec.709** through `settings/f->p0` reading the Room cache. Pinned by Task 1 keeping the existing guard assertions (`"p0"`, `listOf("ld6", "ss4")`), and by Task 3 Step 2 grepping for `selectColorSpace <new profile>` plus `blocked auto Rec.709 write (selection revert)` in the same capture — the guard must fire and the revert must not land.
3. **A new HDR profile fails record start** (`BmdCameraException`) or leaves the preview black — the app's own behaviour, which no code inspection can settle. Pinned by Task 3's per-entry record matrix and its explicit drop criterion.
4. **The sRGB `color-transfer` rewrite fires on a non-sRGB pick**, tagging an HLG/PQ clip as sRGB. Already pinned by the existing `encoderProfile.get() !== srgb` / `encoderProfile.set(null)` assertions (tests line 172-173); Task 1 must not weaken them.
5. **The GL interpose fires on a new pick**, converting on top of the app's own LUT. Pinned by Task 1's assertion that no `uMode 3` branch exists and that `RecordInterpose.releaseDirect()` is still the fallback.

---

### Task 1: Extend `MENU_PROFILE_FIELDS` to all 11 entries

**Files:**
- Modify: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/Hook.kt` (`MENU_PROFILE_FIELDS`, ~line 69)
- Modify: `tests/hook-registration.sh` (menu-list assertion, ~line 116; interpose assertions inside the subshell)
- Modify: `README.md` (rows 59 and 64)

**Interfaces:**
- Consumes: nothing new — the list is read by `hookColorSpaceMenu`, which maps each name with `profile.getDeclaredField(name)` and returns the resulting `ArrayList` as the menu's only input.
- Produces: `MENU_PROFILE_FIELDS: List<String>` containing exactly `w, x, y, z, A, B, C, D, E, F, G` in that order. Later tasks rely on two log lines: `hook installed: availableColorSpaces -> <list>` (fires at app start, proves every field name resolved) and `menu color spaces <original> -> <list>` (fires when the menu opens, proves the replacement reached it). Both print the enum's internal names, e.g. `[REC709, SRGB, ...]`.

- [ ] **Step 1: Replace the menu-list assertion in `tests/hook-registration.sh`**

Replace these two lines (currently ~116-117):

```sh
grep -q 'MENU_PROFILE_FIELDS = listOf("w", "x", "y")' "$HOOK" \
  || { echo "FAIL: menu list must be ColorSpaceProfile w (Rec.709) + x (sRGB) + y (P3 D65)"; exit 1; }
```

with:

```sh
# All 11 constants of ColorSpaceProfile, in declaration order (read from the
# dex <clinit>): w Rec.709, x sRGB, y P3 D65, z P3 D60, A BT.2020 HLG10,
# B Blackmagic Log HDR, C Vendor Log HDR, D BT.2020 HDR10, E BT.2020 HDR10+,
# F BT.2020 PQ Dolby Vision, G BT.2020 HLG Dolby Vision.
grep -q 'MENU_PROFILE_FIELDS = listOf("w", "x", "y", "z", "A", "B", "C", "D", "E", "F", "G")' "$HOOK" \
  || { echo "FAIL: menu list must expose all 11 ColorSpaceProfile constants"; exit 1; }
```

- [ ] **Step 2: Add the interpose guard inside the existing subshell**

Still in `tests/hook-registration.sh`, inside the `( cd androidApp/...; ... )` block, after the line asserting `uMode` in `RecordInterpose.kt`, add:

```sh
  # Only two picks have a shader. A third branch (say -> 3) would map an HDR
  # profile onto a uMode no shader implements, converting on top of the app's
  # own LUT.
  ! grep -qE 'isPick\(pick, [a-z]+, "[^"]+"\) -> 3' Hook.kt \
    || fail "uMode 3 has no shader; interpose must stay sRGB/P3 only"
  grep -q 'RecordInterpose.releaseDirect()' Hook.kt \
    || fail "unknown picks no longer fall back to the direct path"
```

- [ ] **Step 3: Run the tests and confirm they fail**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: FAIL with `menu list must expose all 11 ColorSpaceProfile constants`.

- [ ] **Step 4: Change `MENU_PROFILE_FIELDS` in `Hook.kt`**

Replace:

```kotlin
val MENU_PROFILE_FIELDS = listOf("w", "x", "y")
```

with:

```kotlin
// All 11 ColorSpaceProfile constants, declaration order. The first three were
// the original menu; z..G are the app's own hidden entries (P3 D60 and the
// seven HDR profiles). Read from the dex <clinit> after a Blackmagic update.
val MENU_PROFILE_FIELDS = listOf("w", "x", "y", "z", "A", "B", "C", "D", "E", "F", "G")
```

Do not change `hookColorSpaceMenu`, the selection guard, the session wiring, or the encoder tag hook — Task 1's whole point is that they already behave correctly for unknown picks.

- [ ] **Step 5: Update `README.md`**

Row 59 of the table — replace `Exposes the sRGB and P3 D65 entries by supplying the Camera2 profile and capability keys the menu is gated on.` with `Exposes all 11 of the app's own ColorSpaceProfile entries (Rec.709, sRGB, P3 D65, P3 D60 and seven HDR profiles) by supplying the Camera2 profile and capability keys the menu is gated on.`

Line 64 — append after `...converts the recorded pixels through the module's GL path.`:

`Every other profile (P3 D60, BT.2020 HLG10, Blackmagic Log HDR, Vendor Log HDR, BT.2020 HDR10, BT.2020 HDR10+, both Dolby Vision entries) stays on the direct path and is handled entirely by the app.`

- [ ] **Step 6: Run the tests and confirm they pass**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: all six scripts print their PASS line, exit 0.

- [ ] **Step 7: Commit**

```bash
git add androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/Hook.kt tests/hook-registration.sh README.md
git commit -m "Color space menu: expose all 11 ColorSpaceProfile constants"
```

---

### Task 2: Build on CI and install

**Files:**
- Create: `$PREFIX/tmp/opencode/art/bmc-profile/unpacked/app.apk` (downloaded artifact)

**Interfaces:**
- Consumes: Task 1's commit on `master`.
- Produces: an installed build whose log line `menu color spaces [REC709] -> [...]` is what Task 3 reads.

- [ ] **Step 1: Push and watch CI**

```bash
git push origin master
RID=$(gh run list --limit 1 --json databaseId --jq '.[0].databaseId')
gh run watch "$RID" --exit-status
gh run list --limit 1
```
Expected: `completed success`.

- [ ] **Step 2: Download and unpack the artifact**

```bash
rm -rf $PREFIX/tmp/opencode/art/bmc-profile
gh run download "$RID" -D $PREFIX/tmp/opencode/art/bmc-profile
cd $PREFIX/tmp/opencode/art/bmc-profile
unzip -o -q wont-be-scamsunged-module/wont-be-scamsunged.zip -d unpacked
```

- [ ] **Step 3: Ask for install approval, then install**

Ask via the question tool (fresh `su` approval is required each time). On approval:

```bash
su -c "pm install -r $PREFIX/tmp/opencode/art/bmc-profile/unpacked/app.apk"
su -c "logcat -c"
```
Expected: `Success`.

---

### Task 3: Verify the menu and run the record matrix

**Files:**
- Read-only: logcat, `/sdcard/DCIM/Blackmagic Camera/*.mp4`
- Modify (only if an entry fails): `Hook.kt`, `tests/hook-registration.sh`, `README.md`

**Interfaces:**
- Consumes: Task 2's installed build.
- Produces: a `MENU_PROFILE_FIELDS` in which every listed entry has a recorded clip proving it works, plus a short matrix reported back.

- [ ] **Step 1: Confirm all 11 entries reach the menu**

Start Blackmagic Camera. First check that every field name resolved — this fires at app start, before the menu is ever opened:

```bash
su -c "logcat -d -s WontBeScamsunged:*" | grep -E 'hook installed: availableColorSpaces|menu hook failed'
```
Expected: `hook installed: availableColorSpaces -> [REC709, SRGB, P3D65, P3D60, BT2020_HLG10, BT2020_LOG, BT2020_VENDOR_LOG, BT2020_HDR10, BT2020_HDR10_PLUS, BT2020_DOLBY_VISION_PQ, BT2020_DOLBY_VISION_HLG]` and **no** `menu hook failed`. A single wrong field name throws inside `getDeclaredField`, so this line is absent and the menu silently keeps the app's own answer — that is Review Focus 1.

Then open the color-space menu:

```bash
su -c "logcat -d -s WontBeScamsunged:*" | grep 'menu color spaces'
```
Expected: the same 11 names after `->`.

Those are the enum's *internal* names, not the display labels — the existing log line already prints `-> [REC709, SRGB, P3D65]`, so that is what `toString()` returns. `pickName` therefore also logs `BT2020_HLG10` rather than `BT.2020 HLG10`; that is log text only and needs no change.

If either line shows fewer than 11, stop: an obfuscated field name is wrong for this build — re-derive it from the dex with the `enumnames.py` reader in `$PREFIX/tmp/opencode/art/` before continuing.

- [ ] **Step 2: Record one short clip per new profile**

For each of `P3 D60, BT.2020 HLG10, Blackmagic Log HDR, Vendor Log HDR, BT.2020 HDR10, BT.2020 HDR10+, BT.2020 PQ Dolby Vision, BT.2020 HLG Dolby Vision`: select it, record a few seconds, note the clip name.

After each selection, and again at the end, collect the evidence in one pass:

```bash
su -c "logcat -d" | grep -aE 'BmdCameraException|selectColorSpace|blocked auto Rec.709|Rec.709 write allowed|interpose pick=|interpose skip:'
ls -lt "/sdcard/DCIM/Blackmagic Camera/" | head -12
```

Read this as: `selectColorSpace <new profile> allow=false` proves the pick was taken; `blocked auto Rec.709 write (selection revert)` proves session setup tried to revert it and the guard stopped it (Review Focus 2). `interpose pick=` must be **absent** for these profiles — the interpose only knows sRGB and P3, so seeing it means an HDR pick was misrouted into the GL path (Review Focus 5). `BmdCameraException` or a missing clip means the profile is rejected (Review Focus 3).

- [ ] **Step 3: Read each clip's tag**

For each new clip, run the two probes used throughout this project:

The `colr` box is the tag; `ffprobe` follows the box, not the bitstream, so read both:

```bash
F="/sdcard/DCIM/Blackmagic Camera/<clip>.mp4"
ffprobe -v error -select_streams v:0 -show_entries stream=color_primaries,color_transfer -of default=nw=1 "$F"
python3 - "$F" <<'PY'
import sys
d = open(sys.argv[1], 'rb').read()
i = d.find(b'colr')
print('nclx:', d[i+8:i+14].hex(' ') if i != -1 else 'no colr box')
PY
```

Then rename the box away to read the VUI, and probe that copy:

```bash
python3 - "$F" <<'PY'
import sys
d = open(sys.argv[1], 'rb').read()
i = d.find(b'colr')
out = d[:i] + b'xolr' + d[i+4:] if i != -1 else d
open('/data/data/com.termux/files/usr/tmp/opencode/art/nobox.mp4', 'wb').write(out)
PY
ffprobe -v error -select_streams v:0 -show_entries stream=color_primaries,color_transfer -of default=nw=1 \
  $PREFIX/tmp/opencode/art/nobox.mp4
```

`nclx` bytes are ISO codes: `01 0d 01` = bt709/sRGB/bt709, `09 12 09` = bt2020/HLG/bt2020nc, `09 10 09` = bt2020/PQ/bt2020nc.

Expected: a tag consistent with the profile chosen — `bt709` for P3 D60, `bt2020`/`arib-std-b67` or `smpte2084` for the HLG/PQ entries.

- [ ] **Step 4: Drop every entry that failed**

If any profile produced no clip, a `BmdCameraException`, a black preview, or a tag contradicting the profile: remove that field from `MENU_PROFILE_FIELDS`, remove it from the README sentence added in Task 1 Step 5, keep the exact-literal assertion in step 1 of Task 1 in sync with the shortened list, then:

```bash
for t in tests/*.sh; do sh "$t" || exit 1; done
git add -A && git commit -m "Color space menu: drop <name>, it fails record start"
```

If all eight passed, commit the matrix into the ledger instead:

```bash
git add .superpowers/sdd/2026-12-06-gl-record-interpose/progress.md
git commit -m "Ledger: color space profile matrix, 11 entries verified"
```

- [ ] **Step 5: Report**

Short Indonesian report: how many of the 11 entries survived, the tag each new clip carries, and any entry dropped with its symptom. No `cameraserver` mention.
