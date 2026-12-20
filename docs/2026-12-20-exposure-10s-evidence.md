# Bukti eksposur 10 detik — SM-A356E

Ditulis 2026-12-20; diperbarui hari yang sama setelah rekaman logcat kamera
bawaan. File mentah: `$PREFIX/tmp/opencode/stock-10s-logcat.txt` (12 MB) dan
`stock-10s-dumpsys.txt` (396 KB) — di area tmp, bisa dibersihkan kapan saja;
baris kunci sudah dikutip di bawah.

## 1. Foto 10 detik dari kamera bawaan, 2026-12-20 (terverifikasi)

- Foto: `/sdcard/DCIM/Camera/20261220_143534.jpg` (4080×3060; nama file =
  waktu mulai shot, 14:35:34).
- EXIF: Exposure Time `10` detik, F 1.8, ISO 50, 4,7 mm (25 mm eq.),
  Software `A356EXXS5CYJ1` (firmware — ditulis kamera bawaan, bukan export
  pihak ketiga).
- Bukti fisik: adegan indoor, tapi gambar **meledak putih** (mean luma 211,
  highlight clipping 0–255). Adegan segini di ISO50/F1.8 normalnya cukup
  ±1/60 dtk; 10 dtk = ±600× kelebihan. Exposure diterapkan secara fisik,
  bukan sekadar echo EXIF.
- Logcat jendela shot:
  - `14:35:34.293 SoundManager: LONG_EXPOSURE_SHUTTER_START`
  - `14:35:34.421 WNC]VendorCaptureFrameSelecto: LongExposureShot camIndex:0 exposureTime:10000000 captureCount:1` (satuan µs → 10 dtk, capture tunggal)
  - `14:35:44.790 SoundManager: LONG_EXPOSURE_SHUTTER_STOP`
  - Jeda START→STOP = **10,5 detik** — pengukuran waktu independen yang cocok
    dengan exposure 10 dtk.

## 2. Foto lama pendukung (terverifikasi)

- `/sdcard/DCIM/1756137605619.jpg` — 2025-08-25, langit malam berbintang,
  EXIF Exposure Time `10` dtk, ISO 800, F 1.8; watermark tertanam di piksel:
  `Galaxy A35 5G` / `35mm f/1.8 10s ISO800` + logo SAMSUNG. Export Lightroom
  (nama epoch, `DateTimeOriginal` hilang), mean luma 51,6.
- Catatan: scan 1053 foto di `DCIM/Camera` sebelum ini tidak menemukan satu
  pun eksposur ≥ 1 detik (terlama 1/4 dtk) — foto 10 dtk memang langka.

## 3. Vendor key 80070005 — terverifikasi dari dumpsys

Dari `dumpsys media.camera`:

- Publik: `android.sensor.info.exposureTimeRange (f0003) = [30000, 100000000]`
  ns (30 µs–100 ms) — inilah yang diiklankan ke aplikasi pihak ketiga.
- Vendor: `samsung.android.sensor.info.exposureTimeRange (80070005) =
  [166667, 10000000000]` ns (0,167 ms–10 dtk), tipe int64[2], section
  `samsung.android.sensor.info`. (Angka lama "166.667 µs" pada catatan sesi
  sebelumnya salah satuan — yang benar ns.)
- Deskriptor tag vendor juga memuat `0x8006000e (exposureTimeInternal)`,
  `0x80060002 (wdrExposureTime)`, `0x8006000f (sensitivityInternal)` di
  section `samsung.android.sensor` — kandidat status/kontrol exposure internal.

## 4. Aplikasi pihak ketiga tetap di-clamp HAL (terverifikasi dari run probe)

`/sdcard/Download/rawprobe-1220-132629.txt` (2026-12-20):

```
diiklankan eksposur=30000-100000000ns  frameDurasi=16665880-142857142ns  sensitivitas=25-3200
minta=10000000000ns  dilapor=10000000000ns  frame=100000000ns  luma=25.2  iso=25  ae=CONTROL_AE_STATE_INACTIVE
```

Maks yang diiklankan hanya 100 ms. Nilai 10 detik hanya di-echo (`dilapor`);
`frame` ter-clamp ke 100 ms. `frame` juga tidak bisa dipercaya: untuk minta
0,5 dtk dan 1 dtk ia mengecho 500 ms dan 1 dtk — di luar rentang iklan
142 ms. Luma datar 27.7→25.2 padahal exposure diminta naik 100×, `iso` tetap
25 dan AE mati → HAL menerima lalu mem clamp sendiri. Klaim
"`dilapor == minta` berarti eksposur diterapkan" terbukti salah.

## 5. Jalur kamera bawaan di dex (terverifikasi)

Sumber: `/system/priv-app/SamsungCamera/SamsungCamera.apk` → `classes3.dex`
(ekstraksi di `$PREFIX/tmp/opencode/samsungcam/`): `TakePictureRequest`,
`isLongExposureShot`, `MakerPublicKey`, `NATIVE_COMMAND_SET_EXPOSURE_TIME`,
`setExposureTime` (menangani `SENSOR_EXPOSURE_TIME`), plus graph
`com.samsung.android.camera.core2.*`. Riset pihak ketiga
(github.com/illusionyy/SamsungCamera-Research) mencatat konstanta
`0xf4240 = 10 seconds` di cabang `isLongExposureShot()`.

## Belum terverifikasi

- Key kontrol mana yang benar-benar dibuka kamera bawaan: logcat pada
  verbosity default tidak mencatat request metadata (`setExposureTime` dan
  `SENSOR_EXPOSURE_TIME` nihil di log). Perlu log verbosity HAL atau
  penelusuran field `MakerPublicKey` di dex.
- Kode HAL (`.so`) yang menerapkan 10 detik belum dibuka — analisis statis
  berhenti di dex + dumpsys.
