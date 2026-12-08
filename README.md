# Won't be Scamsunged

Root-powered Material 3 control panel for Samsung's SurfaceFlinger background blur (One UI, Android 16).

## Features

- **Live status** — active blur algorithm, `debug.renderengine.blur_algorithm` prop value, SurfaceFlinger PID, the blur switch (`ro.surface_flinger.supports_background_blur`), and whether the running value matches what is pinned for the next boot.
- **Algorithm switcher** — Kawase / Kawase2 (dual-filtering) / Gaussian. Applying asks for confirmation first, then restarts SurfaceFlinger: the UI reloads like a soft reboot (screen black, back to the lock screen), apps stay open.
- **Persist on boot** — the chosen algorithm is written to this module's own `system.prop`, so it is restored after every reboot. An older separate module (`scamsunged-algo`) is migrated into it on flash.

## Requirements

- Root (tested on KernelSU)
- Samsung device with background blur support

## Install

Flash `wont-be-scamsunged.zip` from KernelSU (or Magisk), then open the app and grant root when asked.

The flash pins `debug.renderengine.blur_algorithm=gaussian` in the module's `system.prop`, which takes effect at the soft reboot KernelSU asks for next — the installer deliberately does **not** restart SurfaceFlinger itself, so you only see one UI reload instead of two.

That same file also pins `ro.surface_flinger.supports_background_blur=1` and `ro.surface_flinger.blur_disabled_by_default=0`, so the module turns blur **on** rather than only choosing which algorithm blurs. The app shows the switch as **Blur switch** and can turn it on immediately if it ever reads `off`.

It is a **systemless** module: no `system/` tree, so nothing is mounted over a read-only partition. The only writes are the module's own files under `/data/adb/modules` and the companion APK, which `pm install` puts in `/data/app` — both live on `/data` and both go away when you remove the module.

The KernelSU **Action** button runs `action.sh`, which only reports status (prop, active algorithm, SurfaceFlinger PID, value on next boot) and points you at the app — it never restarts SurfaceFlinger.

## Hooking (required for blur on One UI)

`system.prop` turns the blur switch on at boot, but Samsung's own gate for it lives inside the SystemUI process — only a hook can open it. The same hook flips two more feature keys: the One UI Home animation tier (`HighEnd` instead of stock `LowEnd`) and the AOD clock transition (`clocktransition`). Flash these three ZIPs in this order, each through the KernelSU manager:

1. **Zygisk Next** — provides the Zygisk API that LSPosed runs on.
2. **LSPosed** — the Xposed framework. Take it from `@LSPosedArchives`, the official CI-builds channel; be aware of its own warning: CI builds are unstable and debug builds carry telemetry.
3. **`wont-be-scamsunged.zip`** — this module.

The first two are other projects' modules and are **not** bundled in ours. If Zygisk Next misbehaves on your build, ReZygisk — the open-source Zygisk implementation — is a drop-in alternative.

One-time setup: open the LSPosed manager, enable **Won't be Scamsunged**, set its scope to `com.android.systemui`, `com.sec.android.app.launcher` (the app switcher and app drawer run there, not in SystemUI), `com.sec.android.app.camera` and `com.blackmagicdesign.android.blackmagiccam` (Blackmagic Camera — the hook fabricates the Camera2 color-space keys its menu is gated on), then reboot. LSPosed only suggests new scope entries when the module is first enabled: on an existing install, add Blackmagic Camera by hand and force-stop the app afterwards.

Verify the hook loaded:

```sh
adb logcat -d | grep WontBeScamsunged
```

`loaded in com.android.systemui`, `loaded in com.sec.android.app.launcher`, `loaded in com.sec.android.app.camera` and `loaded in com.blackmagicdesign.android.blackmagiccam` mean the framework picked the module up (the Blackmagic line appears when that app starts); the lines after it report which flags were forced.

- No `loaded in` line at all → the framework did not load the module: re-check the three ZIPs and the scope.
- `loaded in` present but no flag forced (only `not found` lines) → this One UI build needs an updated flag list, and blur stays off.

Blur is not guaranteed on every One UI build — the hook only forces the flags Samsung's own code reads.

### What the hook does

| Hook | Effect |
| --- | --- |
| SystemUI floating-feature keys and `CoreRune` blur flags | Forces the blur gate on (`TRUE`). |
| One UI Home animation tier and AOD item | Sets the launcher tier to `HighEnd` and enables `clocktransition`. |
| Blackmagic Camera color-space menu | Exposes all 11 of the app's own ColorSpaceProfile entries (Rec.709, sRGB, P3 D65, P3 D60 and seven HDR profiles) by supplying the Camera2 profile and capability keys the menu is gated on. |
| Record output interposition (`createCaptureSession`) | For sRGB / P3 D65 picks, swaps the recording output for a module-owned surface, converts BT.709 frames on a GL thread, and forwards them with their original timestamps. Rec.709 stays on the direct path. |

### Record behavior

- Selecting Rec.709 leaves recording untouched; selecting sRGB or P3 D65 converts the recorded pixels through the module's GL path. Every other profile (P3 D60, BT.2020 HLG10, Blackmagic Log HDR, Vendor Log HDR, BT.2020 HDR10, BT.2020 HDR10+, both Dolby Vision entries) stays on the direct path and is handled entirely by the app.
- On an sRGB pick the `colr` tag reads `iec61966-2-1` (ISO 13) and the HEVC VUI says sRGB; Rec.709 picks still read `bt709`. The tag is a label, not proof the pixels were converted — check the frames.
- If the recording output cannot be identified or swapped, the hook logs `interpose skip: <reason>` and falls back to the untouched Rec.709 path, so a failed interposition never produces a black or broken clip.
- Known watch item: the preview may show a color shift when sRGB / P3 D65 is selected; recording is the path this conversion targets.
- Look for `interpose pick=`, `interpose skip:` and `session output:` in the `WontBeScamsunged` logcat lines when checking a session.

## Build

Built by GitHub Actions only — push a tag starting with `v`. A tag produces one artifact, the signed module ZIP, attached to the release; the CI packaging step asserts the ZIP is systemless before it ships. Tags containing `-` (e.g. `v0.0-test`) build without publishing a release.

Each run generates a throwaway keystore, so an upgrade over an already-installed app fails signature check and `customize.sh` falls back to uninstall+install (the app keeps no state). To make upgrades install cleanly, add repo secrets `KEYSTORE_B64` (base64 of a `.keystore`, alias `scamsunged`) and optionally `KEYSTORE_PASS` (defaults to `scamsunged`).

## Notes

- This repository previously hosted the **LiveBlur** LSPosed module. Old source and releases remain in git history (tags `v1.x`).
- This app only controls the SurfaceFlinger blur algorithm. Blur radius and shade behavior live in SystemUI (LiveBlur module territory).
