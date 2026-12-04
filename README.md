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

## Build

Built by GitHub Actions only — push a tag starting with `v`. A tag produces one artifact, the signed module ZIP, attached to the release; the CI packaging step asserts the ZIP is systemless before it ships. Tags containing `-` (e.g. `v0.0-test`) build without publishing a release.

Each run generates a throwaway keystore, so an upgrade over an already-installed app fails signature check and `customize.sh` falls back to uninstall+install (the app keeps no state). To make upgrades install cleanly, add repo secrets `KEYSTORE_B64` (base64 of a `.keystore`, alias `scamsunged`) and optionally `KEYSTORE_PASS` (defaults to `scamsunged`).

## Notes

- This repository previously hosted the **LiveBlur** LSPosed module. Old source and releases remain in git history (tags `v1.x`).
- This app only controls the SurfaceFlinger blur algorithm. Blur radius and shade behavior live in SystemUI (LiveBlur module territory).
