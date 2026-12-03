# LiveBlur

LSPosed module to enable live SystemUI blur on Samsung mid-range devices (tested on Galaxy A35 / SM-A356E, One UI 8.0 / Android 16).

## What it does

Samsung disables live blur on mid-range devices by omitting `SEC_FLOATING_FEATURE_GRAPHICS_SUPPORT_3D_SURFACE_TRANSITION_FLAG` from `floating_feature.xml`. This causes all blur flags (`FW_WINDOW_BLUR_SUPPORTED`, `FW_STACKED_BLUR_SUPPORTED`, `QUICK_PANEL_BLUR_DEFAULT`, `LOCKUI_BLUR`, etc.) to evaluate to `false`.

This module hooks `SemFloatingFeature.getBoolean()` in the `com.android.systemui` process and returns `true` for that key, enabling:

- Quick panel blur
- Lock screen blur
- Bouncer blur
- Window blur in dialogs
- Stacked/live blur rendering

Because `CoreRune.<clinit>` runs before LSPosed can install the hook (its blur flags are already `false` when SystemUI starts), the module also force-sets `CoreRune.FW_WINDOW_BLUR_SUPPORTED` and `CoreRune.FW_STACKED_BLUR_SUPPORTED` to `true` at load time. Without this, `View.semSetBlurInfo` rejects blur with "This model doesn't support window blur!".

## Requirements

- LSPosed (Zygisk or Riru)
- Samsung device with One UI 8.0+ (Android 15+)
- KernelSU / Magisk root

## Install

1. Download `LiveBlur.apk` from [Releases](../../releases)
2. Open **LSPosed Manager** → **Modules** → **Install APK**
3. Enable the module and scope it to **com.android.systemui**
4. Reboot

## Build

Push a tag `v*` to trigger the GitHub Actions build, or run the workflow manually.

## Rollback

Disable the module in LSPosed Manager and reboot. If SystemUI crashes, use LSPosed safe mode (hold volume key during boot).
