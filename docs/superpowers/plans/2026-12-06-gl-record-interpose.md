# Plan: GL Record Interpose (fase 1: sRGB + P3)

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan, then `superpowers:requesting-code-review` for each task.

**Goal:** Replace Approach A (session `colorSpace`, proven dead) with in-process GL interposition: the record output surface is swapped for a module-owned `SurfaceTexture`; a module GL thread converts pixels (BT.709 decode → RGB → sRGB/P3 encode) and blits them into the original encoder input surface with the original timestamp. Rec.709 = no interposition, direct path unchanged.

**Architecture:** One new file `RecordInterpose.kt` (~300 lines: shader + EGL lifecycle + SurfaceTexture + per-session state + failure flag) plus a rework of `hookSessionColorSpace` in `Hook.kt` (decision + surface identification + swap + failure contract). Design source of truth: `docs/superpowers/specs/2026-12-06-gl-record-interpose-design.md` (approved; argue from it, do not re-derive).

**Tech Stack:** Kotlin (Xposed/LSPosed hooks), GLSL ES 3.0 fragment shader, EGL 1.4 (`EGL14`), existing test harness `tests/*.sh`, GitHub Actions build (no local compile).

## Global Constraints

- **No local compilation** — build only on GitHub Actions (`gh workflow run` / push → CI). Local verification = `sh tests/*.sh` + review.
- **Writes:** only inside repo `~/systemui-dump/LiveBlur`, `$PREFIX/tmp/opencode/art/`, `/sdcard/Download/`. Everything else read-only.
- **No `su` without per-invocation approval** (ask via question tool; each probe needs its own approval).
- **Pinned obfuscated names** in `Hook.kt` (`n2`, `g.h.q`, `settings/f`, menu `w/x/y`, `c/b/d94/nm7`) are for Blackmagic 3.5.1.0044 only → mark every pin with `shortcut:` (pattern already used in `Hook.kt` and README).
- **Release notes / Telegram:** English, no `cameraserver` mention. Version `v1.3.0` (tags `v*` without `-`). `versionCode` stays `1`.
- **`gh` CLI:** must run with cwd inside the repo (`cd ~/systemui-dump/LiveBlur` first).
- **Failure contract (hard requirement):** every failure path degrades to Rec.709 direct (never a black or broken recording). Sticky per-process `interposeDisabled` flag; async `onConfigureFailed` → same disable.
- **Logs must match design:** `interpose pick=<nama> size=<WxH>`, `interpose skip: <reason>`, `session output: type=<t> size=<WxH>`, `gl ready`, `gl thread died`, `gl frame error`. Keep existing guard log `blocked auto Rec.709 write`.
- **User-facing report language:** Indonesian (bahasa-inti); code comments English.

## Current State

- Repo HEAD `d3ec198`; untracked: design doc (this plan's source) + previous plan `2026-12-06-color-space-session.md`.
- `hookSessionColorSpace` (Hook.kt:395-483) = the only code to change for the hook; body currently: pick capture (n2/m2), session ColorSpace write (Rec.709/sRGB/P3) + `clearColorSpace()`, guard `autoRec709` write-block, fallback Rec.709 on failure.
- `createAndroidStubs.sh` already stubs EGL/GLES/RS classes; new `EGL14` calls used by `RecordInterpose.kt` must exist there (CI will fail compile if missing — add stubs in the same task).
- `tests/hook-registration.sh:146-148` asserts `clearColorSpace()` + BT.709 → must be replaced.
- `tests/xposed-wiring.sh` and `README.md` module-signature checks: unchanged behavior, but update README hooks table + behavior sections (see Task 5).
- Live root logcat logger still running in background (`$PREFIX/tmp/opencode/art/bmc/fresh.log`); kill needs approved su probe (Task 7).

## Tasks

### Task 1: `RecordInterpose.kt` — GL engine

**Files:**
- Create: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/RecordInterpose.kt`

**Step 1:** Write the fragment shader as a Kotlin string constant:

```glsl
#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES uTex;
uniform int uMode;            // 0 = passthrough (identity), 1 = sRGB encode, 2 = P3 encode
in vec2 vTexCoord;
out vec4 fragColor;
const mat3 k709ToRgb = mat3(1.0, 0.0, 0.0,   0.0, 1.0, 0.0,   0.0, 0.0, 1.0); // placeholder: BT.709 luma coeffs as rows, calibrated in Task 6
vec3 encodeSrgb(vec3 c) { return mix(12.92 * c, 1.055 * pow(c, vec3(1.0/2.4)) - 0.055, step(0.0031308, c)); }
vec3 encodeP3(vec3 c) { return encodeSrgb(c); } // placeholder: P3 primaries matrix calibrated in Task 6
void main() {
    vec3 yuv = texture(uTex, vTexCoord).rgb;
    vec3 rgb = clamp(k709ToRgb * yuv, 0.0, 1.0);
    fragColor = vec4(uMode == 0 ? rgb : (uMode == 1 ? encodeSrgb(rgb) : encodeP3(rgb)), 1.0);
}
```

Note: shader constants are placeholders; the real BT.709 matrix (YCbCr → RGB with the app's actual transfer) and P3 primaries matrix are calibrated against the offline predictive model in Task 6. Keep the decode generic so Rec.2020/HLG (fase 2) only changes constants + `uMode`.

**Step 2:** Implement `object RecordInterpose` with:

- `data class Session(val source: Surface, val output: Surface)` — source = module SurfaceTexture's surface, output = original encoder input surface.
- `fun createSession(source: Surface, output: Surface): Session`
- `fun release(session: Session)` — destroy EGL context/surface **before** releasing any producer; call from the failure paths and session teardown.
- `@Volatile var disabled: Boolean` — sticky per-process kill switch; once true, every hook decision returns direct path.
- GL thread (`HandlerThread` "bmc-gl"): `onFrameAvailable` → `eglMakeCurrent` → bind FBO-less default framebuffer → draw → `eglSwapBuffers` to output surface. Texture updated via `SurfaceTexture.updateTexImage()`; `getTimestamp()` passed through (the encoder consumes the SurfaceTexture's timestamps, preserving A/V sync — verify on device in Task 6).
- EGL lifecycle: **create on first frame** (lazy), **destroy before any non-interposed delegation** (failure contract). Wrap every EGL call; any failure → `disabled = true`, log `gl frame error`, release cleanly.
- Per-session `probeLog`: after identification, log `session output: type=<Surface type> size=<WxH>` via `Surface::class.java.getMethod("getType")` reflection (may not exist on all ROMs → try/catch, log `type=unknown`).

**Step 3:** Self-check: no allocation in the frame loop beyond the blit; `finally`-style cleanup so a dead GL thread never leaks EGL state.

### Task 2: Rework `hookSessionColorSpace` (Hook.kt)

**Files:**
- Edit: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/Hook.kt` (`hookSessionColorSpace`, lines ~395-483)

**Step 1:** Delete the Approach A body: `readField(configuration, "mColorSpace")` write, `clearColorSpace()` reflection, the fallback `ColorSpace` writes. Keep: n2/m2 pick capture, `autoRec709` guard + `blocked auto Rec.709 write` log.

**Step 2:** Replace with the interpose decision (beforeHook swap + afterHook restore on `setSessionParameters`):

```kotlin
val pick = capturedPick ?: return
if (RecordInterpose.disabled) return          // sticky kill switch → direct path
if (pick == "Rec.709") return                 // no interposition, direct path
// layered identification (design §failure contract):
//   1. reflect mOutputConfigurations from param.args[0] → each mSurfaces
//   2. media-recorder-sized surface (match configured WxH) → candidate
//   3. no match → log "interpose skip: <reason>", return (direct path)
// log "interpose pick=<nama> size=<WxH>"
// swap: candidate surface → RecordInterpose.createSession(source, output)
// failure paths (any throw): RecordInterpose.release(...), RecordInterpose.disabled = true,
//   log "interpose skip: <reason>", and restore original output surface so the direct path runs
```

**Step 3:** Wrap the callback passed to `setSessionParameters` so an async `onConfigureFailed` also triggers the same disable + release (design §failure contract). The wrapped callback must delegate to the original `mStateCallback` unchanged on success.

**Step 4:** Keep the existing `guard autoRec709` block ordering intact (guard must still fire before any write).

**Step 5:** Self-check: grep `Hook.kt` for `clearColorSpace` → 0 hits; `interpose pick=`, `interpose skip:`, `session output:`, `uMode=0` present; guard log unchanged.

### Task 3: Wire + stubs

**Files:**
- Edit: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/Hook.kt` (only if a call site needs the surface list — Task 2 already reads it from `param.args[0]`)
- Edit: `androidApp/src/main/kotlin/com/dxnz/wontbescamsunged/createAndroidStubs.sh` (add any `EGL14`/`GLES20`/`SurfaceTexture` methods newly referenced by `RecordInterpose.kt` that the existing stubs lack — mirror existing stub style)

**Step 1:** Diff `RecordInterpose.kt`'s Android API calls against `createAndroidStubs.sh`; add missing method stubs (same pattern as existing `EGL14` stubs).

**Step 2:** Self-check: every `EGL14.`/`GLES20.`/`SurfaceTexture.` call in `RecordInterpose.kt` has a matching stub (grep both files).

### Task 4: Tests

**Files:**
- Edit: `tests/hook-registration.sh` (lines 146-148)

**Step 1:** Replace the Approach A asserts:

```bash
# GL interpose (fase 1) — approach A (session colorSpace) removed
! grep -q "clearColorSpace" Hook.kt || fail "Approach A clearColorSpace still present"
grep -q 'interpose pick=' Hook.kt || fail "interpose pick log missing"
grep -q 'interpose skip:' Hook.kt || fail "interpose skip log missing"
grep -q 'session output:' RecordInterpose.kt || fail "session output probe log missing"
grep -q 'uMode' RecordInterpose.kt || fail "shader uMode missing"
grep -q 'blocked auto Rec.709 write' Hook.kt || fail "guard log missing"
```

**Step 2:** Keep all other asserts (guard, menu fields, n2 capture) unchanged.

**Step 3:** Run locally: `sh tests/hook-registration.sh && sh tests/xposed-wiring.sh` (read-only greps — allowed without CI).

### Task 5: Docs + README

**Files:**
- Edit: `README.md` (hooks table: replace the `SessionConfiguration.setColorSpace` row with the interpose row; behavior section: replace Approach A bullet with interpose bullet; add `interpose skip` fallback note)
- Commit: `docs/superpowers/specs/2026-12-06-gl-record-interpose-design.md` (currently untracked)

**Step 1:** README updates — keep the English, no-`cameraserver` rule; mention `colr` tag stays `bt709` (gamma tag = label) and preview color-shift as a known watch item.

**Step 2:** Commit the design doc together with the code commit (or first).

### Task 6: Build + on-device verification

**Files:** none (verification only)

**Step 1:** Push to master → CI runs `tests/*.sh` then compiles; `gh run list` until green. If CI compile fails on stubs → fix Task 3, push again.

**Step 2:** Install via approved su probe: `pm install -r <apk>` (versionCode stays 1). Ask approval before the su invocation.

**Step 3:** On-device verification per design §acceptance:
1. **Identity clip first:** flip the temporary `const val FORCE_IDENTITY = true` in `RecordInterpose.kt` (removed after the test) so every pick runs `uMode=0` passthrough → clip must match a Rec.709 control clip (proves swap + timestamps + no corruption). Check A/V sync.
2. **Predictive model:** offline python decode_709 → matrix → encode_srgb vs actual sRGB/P3 clip; MAD ≈ noise floor (1–2 LSB) = pass.
3. **Probe logs:** `session output: type= size=` present per session; `interpose skip:` reasons inspected.
4. **Preview check:** watch for color shift on the preview (known risk: shader assumes BT.709); note it, do not block on it.
5. If model mismatches → calibrate `k709ToRgb`/P3 matrix constants in the shader (Task 1) and repeat from step 1.

**Step 4:** If calibration needs multiple rounds, each round = new build (CI) + install (su probe, approved each time).

### Task 7: Ledger + cleanup + report

**Files:**
- Edit: `$PREFIX/tmp/opencode/art/ledger.md` (Session 10 append — the blocked verification is now answered by the new approach)

**Step 1:** Append Session 10 entry: Approach A verdict (no pixel conversion, stop condition hit) + decision (GL interpose) + verification results.

**Step 2:** Kill the background su logcat logger (approved probe): `pkill -f "logcat -v time"`.

**Step 3:** Short Indonesian report to the user: what shipped, verification numbers, known risks (preview shift, colr stays bt709, idle 4K blit power → gating = fase lanjutan), and the next decision (fase 2 Rec.2020/HLG or stop). No `cameraserver` mention.

## Verification

1. `sh tests/hook-registration.sh` + `sh tests/xposed-wiring.sh` pass locally (read-only).
2. CI green (tests → stubs → assembleRelease) — no local compile.
3. On-device: identity clip passes, predictive model MAD ≈ noise floor, probe logs present, preview acceptable.
4. Repo: design doc committed, README updated, ledger appended.

## Success Criteria

- sRGB/P3 recorded clips show correct converted pixels (predictive model match) while Rec.709 clips are untouched.
- Any failure (hook throw, EGL fail, async configure fail) degrades to Rec.709 direct — never a black/broken recording.
- All CI checks green; versionCode stays 1; release notes English, no `cameraserver`.
