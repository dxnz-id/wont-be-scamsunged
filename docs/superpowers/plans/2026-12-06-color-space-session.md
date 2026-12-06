# Plan: Wire pick color space ke sesi kamera (Approach A)

Spec: `docs/superpowers/specs/2026-12-06-color-space-session-design.md` (disetujui)
Baseline: v1.2.0 `fd943a1` · Blackmagic Camera 3.5.1.0044 · build hanya di GitHub Actions

## Context yang tidak boleh ditebak implementor

- **Read source pick**: `com.blackmagicdesign.android.settings.f` (SETTINGS_MANAGER_CLASS)
  field `q` = pl5; di dalamnya field `f` (tp6 StateFlow) → `getValue()` → `ColorSpaceProfile`.
  Instance `settings/f` ada di `com.blackmagicdesign.android.camera.model.g` field `h`
  (terbukti: `n2` menggunakannya untuk `settings/f;->N0`).
- **Capture point**: method `n2` pada `camera/model/g` — berjalan tiap start sesi, sebelum
  `createCaptureSession`. Pakai `XposedBridge.hookAllMethods` (proto 6-argumen tidak dipakai).
- **Apply point**: `android.hardware.camera2.impl.CameraDeviceImpl.createCaptureSession(`
  `android.hardware.camera2.params.SessionConfiguration)` — class name string (kelas framework,
  hook dengan classLoader `null`), argumen `param.args[0]`.
- **Mapping** (konstanta enum dipantulkan, sudah ada pola `MENU_PROFILE_FIELDS`):
  - `w` (Rec.709) / null / konstanta lain → `sc.clearColorSpace()` — **jangan pernah
    `Named.BT709`** (serverside `dataSpaceFromColorSpace` menolak → session gagal)
  - `x` (sRGB) → `sc.setColorSpace(ColorSpace.Named.SRGB)`
  - `y` (P3 D65) → `sc.setColorSpace(ColorSpace.Named.DISPLAY_P3)`
- `SessionConfiguration.setColorSpace/clearColorSpace` = API 34, `compileSdk = 34` → panggil
  langsung tanpa refleksi.
- Semua log memakai `TAG = "WontBeScamsunged"`.

## Tasks

### 1. Konstanta baru (companion)
- `SESSION_CAPTURE_CLASS = "android.hardware.camera2.impl.CameraDeviceImpl"`
- `CAMERA_MODEL_CLASS = "com.blackmagicdesign.android.camera.model.g"`
- `PICK_FIELD = "q"`, `SETTINGS_H_FIELD = "h"`, `FLOW_FIELD = "f"` + komentar pin-build
  (pola shortcut yang sama dengan guard v1.2.0).

### 2. `@Volatile var pendingPick: Any?` + `hookSessionColorSpace(classLoader)`
- Hook `n2` via `XposedBridge.hookAllMethods(CAMERA_MODEL_CLASS, "n2", cb)` (try/catch →
  `Log.e`): `g.h` → `q` → `f` → `callMethod(flow, "getValue")` → simpan ke `pendingPick`.
- Hook `CameraDeviceImpl.createCaptureSession(SessionConfiguration)` (findAndHookMethod,
  classLoader `null`): resolve `pendingPick` → Named/clear (mapping di atas) →
  `Log.i(TAG, "applyColorSpace <SRGB|DISPLAY_P3|unset> pick=<nama|none>")`.
- Defensif: setiap reflective step dibungkus try/catch → gagal = `pendingPick = null` =
  perilaku hari ini (unset).

### 3. Pasang di `handleLoadPackage` cabang Blackmagic
- Tambah `hookSessionColorSpace(lpparam.classLoader)` setelah `hookColorSpaceSelection`.

### 4. Verifikasi lokal
- `bash tests/hook-registration.sh` → PASS (guard v1.2.0 tak tersentuh; tes ini hanya
  meng-assert guard — pastikan tetap lolos).
- Push ke master → CI GitHub Actions build green (build hanya di CI).

### 5. Verifikasi on-device (iterasi berikutnya, butuh su per-invocation)
- Pick sRGB → buka ulang kamera → logcat `applyColorSpace SRGB` + `createStream ... colorSpace 0`.
- Rekam A/B (pick vs Rec.709) → diff piksel + ffprobe `colr`/`video.colorStandard`.
- Gagal start / preview hitam → revert (hapus fungsi + pemanggil).

## Out of scope
- Perubahan guard v1.2.0, menu hook, characteristic fabrication.
- Telegram announcement (hanya jika user minta).
