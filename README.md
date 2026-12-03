# Won't be Scamsunged

Root-powered Material 3 control panel for Samsung's SurfaceFlinger background blur (One UI, Android 16).

## Features

- **Live status** — active blur algorithm, `debug.renderengine.blur_algorithm` prop value, SurfaceFlinger PID.
- **Algorithm switcher** — Kawase / Kawase2 (dual-filtering) / Gaussian. Applied live by restarting SurfaceFlinger (screen goes dark for a few seconds).
- **Persist on boot** — writes a KernelSU module (`/data/adb/modules/scamsunged-algo`) so the chosen algorithm is restored after every full reboot.

## Requirements

- Root (tested on KernelSU)
- Samsung device with background blur support

## Build

Built by GitHub Actions only — push a tag starting with `v` and grab the signed APK from Releases. Tags containing `-` (e.g. `v0.0-test`) build without publishing a release.

## Notes

- This repository previously hosted the **LiveBlur** LSPosed module. Old source and releases remain in git history (tags `v1.x`).
- This app only controls the SurfaceFlinger blur algorithm. Blur radius and shade behavior live in SystemUI (LiveBlur module territory).
