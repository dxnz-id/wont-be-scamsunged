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

# The keys the hook intercepts. A typo here fails silently at runtime — the
# hook simply never matches and nothing logs an error — so each is asserted.
for key in 3D_SURFACE_TRANSITION_FLAG SUPPORT_CAPTURED_BLUR SUPPORT_PARTIAL_BLUR \
  LAUNCHER_CONFIG_ANIMATION_TYPE FRAMEWORK_CONFIG_AOD_ITEM; do
  grep -q "\"$key\"" "$HOOK" \
    || { echo "FAIL: Hook.kt does not intercept floating feature $key"; exit 1; }
done

# The exact answers: a wrong case (true vs TRUE) or value silently changes
# what every caller sees.
grep -q '"TRUE"' "$HOOK" \
  || { echo "FAIL: Hook.kt does not answer TRUE (the stock case)"; exit 1; }
grep -q '"HighEnd"' "$HOOK" \
  || { echo "FAIL: Hook.kt does not answer HighEnd for the launcher tier"; exit 1; }
grep -q 'aodversion=7,clocktransition' "$HOOK" \
  || { echo "FAIL: Hook.kt does not answer aodversion=7,clocktransition for AOD_ITEM"; exit 1; }

# CoreRune flags we rely on. Same silent-failure mode: a typo only ever shows
# up on-device as "not found" in logcat.
for flag in FW_WINDOW_BLUR_SUPPORTED FW_STACKED_BLUR_SUPPORTED FW_WINDOW_BLUR_SNAPSHOT_AFTER_PREDRAW; do
  grep -q "\"$flag\"" "$HOOK" \
    || { echo "FAIL: Hook.kt does not candidate CoreRune flag $flag"; exit 1; }
done

# String queries must be answered too, or a getString caller bypasses the
# boolean hook and never sees the forced value.
grep -q '"getString"' "$HOOK" \
  || { echo "FAIL: Hook.kt does not hook getString"; exit 1; }

grep -q 'android:name="xposedmodule"' androidApp/src/main/AndroidManifest.xml \
  || { echo "FAIL: manifest missing xposedmodule"; exit 1; }
grep -q 'android:name="xposedscope"' androidApp/src/main/AndroidManifest.xml \
  || { echo "FAIL: manifest missing xposedscope"; exit 1; }

grep -q '<item>com.android.systemui</item>' androidApp/src/main/res/values/arrays.xml \
  || { echo "FAIL: xposed_scope does not target com.android.systemui"; exit 1; }
grep -q '<item>com.sec.android.app.launcher</item>' androidApp/src/main/res/values/arrays.xml \
  || { echo "FAIL: xposed_scope does not target One UI Home"; exit 1; }
grep -q '<item>com.sec.android.app.camera</item>' androidApp/src/main/res/values/arrays.xml \
  || { echo "FAIL: xposed_scope does not target the camera"; exit 1; }
grep -q 'com.sec.android.app.launcher' "$HOOK" \
  || { echo "FAIL: Hook.kt does not accept the One UI Home package"; exit 1; }
grep -q 'com.sec.android.app.camera' "$HOOK" \
  || { echo "FAIL: Hook.kt does not accept the camera package"; exit 1; }
# The scope docs must know the camera too: LSPosed only suggests the scope
# from arrays.xml at first enable, so the README is the only channel for
# installs that already enabled the module.
grep -q 'com.sec.android.app.camera' README.md \
  || { echo "FAIL: README does not mention the camera scope"; exit 1; }

# Blackmagic Camera: the two fabricated Camera2 keys and the objects that
# answer them. A typo in a key name fails silently — get() just returns
# null and the color space menu stays closed.
grep -q '<item>com.blackmagicdesign.android.blackmagiccam</item>' androidApp/src/main/res/values/arrays.xml \
  || { echo "FAIL: xposed_scope does not target Blackmagic Camera"; exit 1; }
grep -q 'com.blackmagicdesign.android.blackmagiccam' "$HOOK" \
  || { echo "FAIL: Hook.kt does not accept the Blackmagic Camera package"; exit 1; }
grep -q 'android.request.availableColorSpaceProfiles' "$HOOK" \
  || { echo "FAIL: Hook.kt does not intercept the color space profiles key"; exit 1; }
grep -q 'android.request.availableDynamicRangeProfiles' "$HOOK" \
  || { echo "FAIL: Hook.kt does not intercept the dynamic range profiles key"; exit 1; }
grep -q 'ColorSpaceProfiles' "$HOOK" \
  || { echo "FAIL: Hook.kt does not fabricate ColorSpaceProfiles"; exit 1; }
grep -q 'DynamicRangeProfiles' "$HOOK" \
  || { echo "FAIL: Hook.kt does not fabricate DynamicRangeProfiles"; exit 1; }
# The menu gate: without COLOR_SPACE_PROFILES(20) in availableCapabilities
# the app keeps offering only its default Rec.709 entry, whatever the
# profile maps say.
grep -q 'android.request.availableCapabilities' "$HOOK" \
  || { echo "FAIL: Hook.kt does not touch availableCapabilities"; exit 1; }
grep -q 'COLOR_SPACE_PROFILES_CAPABILITY: Byte = 20' "$HOOK" \
  || { echo "FAIL: COLOR_SPACE_PROFILES capability id must be 20"; exit 1; }
# Android 16's converter accepts only SRGB(0)/DISPLAY_P3(7)/BT2020_HLG(16);
# any other id (a Named ordinal, BT709=4) fails every session black.
grep -q 'longArrayOf(0L, 7L)' "$HOOK" \
  || { echo "FAIL: Hook.kt must advertise only convertible profile ids"; exit 1; }
if grep -q 'Named\.[A-Z_0-9]*\.ordinal' "$HOOK"; then
  echo "FAIL: Hook.kt packs ColorSpace.Named ordinals instead of profiles-map ids"
  exit 1
fi
# The accessor instrumentation: a missing name here means the fabricated
# objects are never asked, so the menu gate stays out of reach of the logs.
for accessor in getSupportedColorSpaces getSupportedDynamicRangeProfiles getSupportedProfiles; do
  grep -q "$accessor" "$HOOK" \
    || { echo "FAIL: Hook.kt does not instrument $accessor"; exit 1; }
done
# The menu list itself: the lambda that builds it, its entry point, and the
# enum fields the replacement is made of. A typo fails silently — the hook
# never matches and the menu keeps the cache's lone Rec.709 entry.
grep -q 'availableColorSpaces' "$HOOK" \
  || { echo "FAIL: Hook.kt does not target the availableColorSpaces lambda"; exit 1; }
grep -q '"invokeSuspend"' "$HOOK" \
  || { echo "FAIL: Hook.kt does not hook invokeSuspend"; exit 1; }
grep -q 'utils.entity.ColorSpaceProfile' "$HOOK" \
  || { echo "FAIL: Hook.kt does not resolve the ColorSpaceProfile enum"; exit 1; }
# All 11 constants of ColorSpaceProfile, in declaration order (read from the
# dex <clinit>): w Rec.709, x sRGB, y P3 D65, z P3 D60, A BT.2020 HLG10,
# B Blackmagic Log HDR, C Vendor Log HDR, D BT.2020 HDR10, E BT.2020 HDR10+,
# F BT.2020 PQ Dolby Vision, G BT.2020 HLG Dolby Vision.
grep -q 'MENU_PROFILE_FIELDS = listOf("w", "x", "y", "z", "A", "B", "C", "D", "E", "F", "G")' "$HOOK" \
  || { echo "FAIL: menu list must expose all 11 ColorSpaceProfile constants"; exit 1; }
# Selection guard: the pick persists through settings/model/h->F and
# settings/f->p0, and the session's auto rewrite of Rec.709 through p0
# is the revert. A typo in an obfuscated name fails silently — the hook
# never matches and only logcat would say so — so each is asserted.
grep -q 'com.blackmagicdesign.android.settings.model.h' "$HOOK" \
  || { echo "FAIL: Hook.kt does not target selectColorSpace (settings.model.h)"; exit 1; }
grep -q 'com.blackmagicdesign.android.settings.f' "$HOOK" \
  || { echo "FAIL: Hook.kt does not target setColorSpaceProfile (settings.f)"; exit 1; }
grep -q '"p0"' "$HOOK" \
  || { echo "FAIL: Hook.kt does not hook setColorSpaceProfile (p0)"; exit 1; }
grep -q '"F"' "$HOOK" \
  || { echo "FAIL: Hook.kt does not hook selectColorSpace (F)"; exit 1; }
grep -q 'listOf("ld6", "ss4")' "$HOOK" \
  || { echo "FAIL: Hook.kt does not name the menu pick callers"; exit 1; }
# Session wiring (Approach A): the pick is captured at camera model g->n2
# (settings/f->q through g->h) and applied to SessionConfiguration before
# createCaptureSession delegates. Same silent-failure mode as above: one
# renamed field and the pick never reaches the session.
grep -q 'com.blackmagicdesign.android.camera.model.g' "$HOOK" \
  || { echo "FAIL: Hook.kt does not target the camera model (g)"; exit 1; }
grep -q 'SESSION_START_METHOD = "n2"' "$HOOK" \
  || { echo "FAIL: Hook.kt does not hook the session start (n2)"; exit 1; }
grep -q 'PICK_FLOW_FIELD = "q"' "$HOOK" \
  || { echo "FAIL: Hook.kt does not read the pick pl5 (settings.f.q)"; exit 1; }
grep -q 'android.hardware.camera2.impl.CameraDeviceImpl' "$HOOK" \
  || { echo "FAIL: Hook.kt does not target CameraDeviceImpl"; exit 1; }
grep -q '"createCaptureSession"' "$HOOK" \
  || { echo "FAIL: Hook.kt does not hook createCaptureSession"; exit 1; }
# GL interpose (fase 1) — approach A (session colorSpace) removed
# The asserts below use bare source filenames, so run them where they resolve.
fail() { echo "FAIL: $1"; exit 1; }
(
  cd androidApp/src/main/kotlin/com/dxnz/wontbescamsunged
  ! grep -q "clearColorSpace" Hook.kt || fail "Approach A clearColorSpace still present"
  grep -q 'interpose pick=' Hook.kt || fail "interpose pick log missing"
  grep -q 'interpose skip:' Hook.kt || fail "interpose skip log missing"
  grep -q 'session output:' RecordInterpose.kt || fail "session output probe log missing"
  grep -q 'uMode' RecordInterpose.kt || fail "shader uMode missing"
  # Only two picks have a shader. A third branch (say -> 3) would map an HDR
  # profile onto a uMode no shader implements, converting on top of the app's
  # own LUT.
  ! grep -qE 'isPick\(pick, [a-z]+, "[^"]+"\) -> 3' Hook.kt \
    || fail "uMode 3 has no shader; interpose must stay sRGB/P3 only"
  grep -q 'RecordInterpose.releaseDirect()' Hook.kt \
    || fail "unknown picks no longer fall back to the direct path"
  grep -q 'gl window: query failed' RecordInterpose.kt || fail "non-fatal query fallback missing"
  grep -q 'configuredW' RecordInterpose.kt || fail "configured size fallback missing"
  grep -q 'blocked auto Rec.709 write' Hook.kt || fail "guard log missing"
  # Encoder color tag: an obfuscated name here fails silently — the hook
  # never matches and every file keeps color-transfer=3 (SMPTE170M).
  grep -q 'hookEncoderColorTransfer' Hook.kt || fail "encoder tag hook not registered"
  grep -q 'const val ENCODER_FORMAT_CLASS = "d94"' Hook.kt || fail "encoder format class (d94) missing"
  grep -q 'const val COLOR_TRANSFER_KEY = "color-transfer"' Hook.kt || fail "color-transfer key missing"
  grep -q 'param.args\[1\] = 2' Hook.kt || fail "sRGB transfer code (2) not written"
  # ISO 13 is sRGB, not PQ (PQ is 16): AOSP sIsoTransfers has {13,
  # TransferSRGB} and ffmpeg reads nclx 13 back as iec61966-2-1, so C041/C042
  # were already correct. Relaxing the box to 0 turned it into bt709 (C044).
  ! grep -q 'relaxOutputFormat' Hook.kt || fail "colr relax still present"
  # The rewrite stays confined to d94.run: ti2.m0 writes this key into the
  # encoder's own format from a pool thread, and touching it there took the
  # VUI back to bt709 on clip C043.
  grep -q 'encoderProfile.get() !== srgb' Hook.kt || fail "rewrite not confined to d94.run"
  grep -q 'encoderProfile.set(null)' Hook.kt || fail "d94.run confinement not cleared"
  ! grep -q 'MediaMuxer::class' Hook.kt || fail "dead MediaMuxer hook still present"
)
grep -q 'com.blackmagicdesign.android.blackmagiccam' README.md \
  || { echo "FAIL: README does not mention the Blackmagic scope"; exit 1; }

echo "PASS: hook registered, scoped to SystemUI + One UI Home + camera + Blackmagic Camera"
