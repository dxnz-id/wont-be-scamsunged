# Won't be Scamsunged

Root-powered Material 3 control panel for Samsung's SurfaceFlinger background blur (One UI, Android 16).

## Features

- **Live status** — active blur algorithm, `debug.renderengine.blur_algorithm` prop value, SurfaceFlinger PID.
- **Algorithm switcher** — Kawase / Kawase2 (dual-filtering) / Gaussian. Applied live by restarting SurfaceFlinger (screen goes dark for a few seconds).
- **Persist on boot** — writes a KernelSU module (`/data/adb/modules/scamsunged-algo`) so the chosen algorithm is restored after every full reboot.

## Requirements

- Root (tested on KernelSU)
- Samsung device with background blur support

## Install

Flash `wont-be-scamsunged.zip` from KernelSU (or Magisk), then open the app and grant root when asked.

It is a **systemless** module: no `system/` tree, so nothing is mounted over a read-only partition. The only writes are the module's own files under `/data/adb/modules` and the companion APK, which `pm install` puts in `/data/app` — both live on `/data` and both go away when you remove the module.

## Build

Built by GitHub Actions only — push a tag starting with `v`. A tag produces one artifact, the signed module ZIP, attached to the release; the CI packaging step asserts the ZIP is systemless before it ships. Tags containing `-` (e.g. `v0.0-test`) build without publishing a release.

## Notes

- This repository previously hosted the **LiveBlur** LSPosed module. Old source and releases remain in git history (tags `v1.x`).
- This app only controls the SurfaceFlinger blur algorithm. Blur radius and shade behavior live in SystemUI (LiveBlur module territory).
