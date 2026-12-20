# Bukti eksposur 10 detik — SM-A356E

Ditulis 2026-12-20. Menyimpan bukti riset shutter 10 detik supaya tidak hilang
bersama file sementara di perangkat.

## 1. Foto eksposur 10 detik (terverifikasi)

- File: `/sdcard/DCIM/1756137605619.jpg` — 3.243.470 byte, 1831×3352,
  mtime 2025-08-25 23:00:05 +07:00. Nama file epoch = hasil export Adobe
  Lightroom 10.5.1; `DateTimeOriginal` sudah hilang, `Software` = Lightroom.
- EXIF: Make `samsung`, Model `Galaxy A35 5G`, Exposure Time `10` detik,
  F 1.8, ISO 800, Focal Length 4,7 mm (25 mm eq.).
- Watermark tertanam di piksel: `Galaxy A35 5G` / `35mm f/1.8 10s ISO800`
  + logo SAMSUNG. Watermark menulis 35 mm, EXIF menulis 25 mm eq. —
  keduanya dicatat apa adanya.
- Isi: langit malam berbintang; awan di bawah tampak halus — konsisten
  dengan integrasi beberapa detik. Adegan segelap ini dalam 100 ms @ ISO800
  akan jauh lebih gelap.
- Lokasi tidak lazim: root `DCIM/`, bukan `DCIM/Camera/`. Scan 1053 foto di
  `DCIM/Camera` tidak menemukan satu pun eksposur ≥ 1 detik (terlama 1/4 dtk).

## 2. Kamera bawaan punya jalur long-exposure khusus (terverifikasi dari dex)

Sumber: `/system/priv-app/SamsungCamera/SamsungCamera.apk` → `classes3.dex`
(ekstraksi di `$PREFIX/tmp/opencode/samsungcam/`): `TakePictureRequest`,
`isLongExposureShot`, `MakerPublicKey`, `NATIVE_COMMAND_SET_EXPOSURE_TIME`,
`setExposureTime` (menangani `SENSOR_EXPOSURE_TIME`), plus graph
`com.samsung.android.camera.core2.*`. Riset pihak ketiga
(github.com/illusionyy/SamsungCamera-Research) mencatat konstanta
`0xf4240 = 10 seconds` di cabang `isLongExposureShot()`.

## 3. Aplikasi pihak ketiga tetap di-clamp HAL (terverifikasi dari run probe)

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

## Belum terverifikasi

- Angka "vendor key 80070005" (rentang 166.667 µs–10 s) tidak ada di repo,
  dex, maupun `resources.arsc`; sumbernya hanya ringkasan sesi lama.
- Kode HAL (`.so`) yang menerapkan 10 detik belum dibuka — analisis statis
  berhenti di dex.
- Langkah penutup yang belum dijalankan: rekam logcat saat kamera bawaan
  memotret Pro 10 detik untuk melihat key/tag yang benar-benar dikirim.
