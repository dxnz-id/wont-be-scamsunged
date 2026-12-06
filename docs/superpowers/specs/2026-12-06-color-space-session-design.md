# Design: Wire pick color space ke sesi kamera (Approach A)

Tanggal: 2026-12-06 · Status: menunggu persetujuan
Baseline: v1.2.0 (`fd943a1`) · Target app: Blackmagic Camera 3.5.1.0044

## Goal

Saat user memilih sRGB / Display P3 di menu, **rekaman benar-benar dikonversi** — bukan
label saja. Aliran pick → sesi kamera diputus di titik `SessionConfiguration` (approach A,
dipilih user): hook `createCaptureSession`, set `colorSpace` sesuai pick sebelum delegasi ke
framework.

## Latar (ringkas, sudah diverifikasi)

- HAL hanya mengiklankan `{SRGB, DISPLAY_P3}` (format 34/PRIVATE); serverside
  `dataSpaceFromColorSpace` menerima **hanya SRGB, DISPLAY_P3, BT2020_HLG** — `Named.BT709`
  → `ERROR_ILLEGAL_ARGUMENT` → session gagal (catatan lama di Hook.kt: "BT709/4 did exactly
  that"). **Rec.709 harus dibiarkan unset** (default = 709, sudah benar).
- Validasi `isColorSpaceSupported` server-side tidak jalan karena HAL tidak melaporkan
  capability `COLOR_SPACE_PROFILES` → tidak ada risiko penolakan konfigurasi dari sisi
  cameraserver.
- `SessionConfiguration.setColorSpace(Named)` = API 34 (`compileSdk = 34` cukup);
  `clearColorSpace()` juga API 34. Framework perangkat punya
  `CameraDeviceImpl.createCaptureSession(SessionConfiguration)` (dicek di framework.jar).
- Jalur app: pick hanya sampai ke `settings/f;->q`; sesi kama (argumen `a;->N` dari `n2`)
  memakai profile `when(tag)` → hanya `w`(Rec.709)/`A`(BT.2020 HLG10)/null — **bukan pick**.
  Itu sebab `createStream ... colorSpace -1` selalu.

## Read source pick (inti keputusan)

`settings/f;->q` = pl5 berisi **pick saat ini** (`getValue()` → `ColorSpaceProfile`):

- Dibaca app sendiri di `SettingsModel$initialize$2$1$1` (**inisialisasi app** → terisi dari
  Room saat cold launch ✓), `settings/model/h;->h`, `h;->l` (jalur gamma — gamma mengikuti
  pick, terbukti di A/B).
- `settings/f` instance tersedia di `camera/model/g;->h` (field h = SettingsManager), dan
  `n2` (method start-sesi pada model kamera) punya `thisObject` = `g` → hook `n2` before:
  baca `g.h.q` → simpan ke `@Volatile var pendingPick`.
- `n2` selalu berjalan sebelum `createCaptureSession` dalam flow sesi yang sama (n2 → a.N →
  startCameraSession → camera/b;->b → createCaptureSession), termasuk cold launch.
- Jika baca gagal / belum pernah ada → `pendingPick = null` → unset → perilaku hari ini
  (aman).

## Implementasi (Hook.kt, ±25 baris)

1. **Hook baru `camera/model/g;->n2` (before)** — `XposedBridge.hookAllMethods` (hindari
   perlu tahu proto 6 argumennya). Isi `pendingPick`:
   `g.h` → field `q` → field `f` → `getValue()` (refleksi, try/catch → null + `Log.e`).
2. **Hook baru `CameraDeviceImpl.createCaptureSession(SessionConfiguration)` (before)** —
   class name string (kelas @hide, tanpa dependensi compile), `null` classLoader (boot):
   - `pendingPick === w` (Rec.709) / null / unknown → `sc.clearColorSpace()`
   - `=== x` (sRGB) → `sc.setColorSpace(ColorSpace.Named.SRGB)`
   - `=== y` (P3 D65) → `sc.setColorSpace(ColorSpace.Named.DISPLAY_P3)`
   - konstanta lain (z, A..G) → `clearColorSpace()` + log nama (defensif; menu hanya
     menawarkan w/x/y)
   - Log satu baris: `applyColorSpace <SRGB|DISPLAY_P3|unset> pick=<nama|none>` (TAG
     `WontBeScamsunged`) — untuk verifikasi on-device.
3. Konstanta `w/x/y` dipantulkan dari `ColorSpaceProfile` (pola sama dengan guard v1.2.0;
   di-pin ke 3.5.1.0044 — update app membisukan hook, sudah pola yang diterima).
4. Pasang di cabang Blackmagic di `handleLoadPackage`, bersama hook yang ada.

## Verifikasi (on-device, iterasi berikutnya)

1. Pick sRGB → buka ulang kamera → logcat: `applyColorSpace SRGB` +
   `createStream ... colorSpace 0` (SRGB=0; P3=7; unset=-1).
2. Rekam klip A/B same-settings (pick vs Rec.709) → diff piksel + tag `colr`/`video.colorStandard`
   via ffprobe.
3. Cek preview: pergeseran warna (pipeline GL mungkin mengasumsikan 709) → jika iya,
   evaluasi; **jika kamera gagal start / preview hitam → revert hook** (hook kecil,
   satu fungsi, mudah dicabut).
4. `bash tests/hook-registration.sh` tetap PASS (guard lama tak tersentuh).

## Rollback

Hapus `hookSessionColorSpace()` + pemanggilnya; guard v1.2.0 tidak diubah.

## Risiko yang diketahui

- Preview bisa bergeser warnanya (GL asumsi 709) — dilihat di langkah verifikasi 3.
- HAL bisa menandai buffer tanpa mengonversi (A/B tak berbeda → berhenti, jangan teruskan).
- Nama field `h`/`q`/`f` dan method `n2` pin ke 3.5.1.0044 (pola sama dengan hook sedia ada).
