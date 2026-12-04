# Menyalakan blur dari modul (A + C)

Tanggal: 2026-12-03 · Status: menunggu persetujuan

## Intent / why

Modul sekarang hanya **memilih algoritma** blur (`debug.renderengine.blur_algorithm`).
Pengguna minta modul juga bisa **menyalakan** blur-nya.

Ternyata "nyalakan blur" itu tiga lapis terpisah:

| Lapis | Apa yang dikendalikan | Bisa dari modul shell? |
|---|---|---|
| SurfaceFlinger | `ro.surface_flinger.supports_background_blur` — kalau `0`, SF cetak *"Disabling blur effects"* dan blur mati total | **Ya** — `resetprop` |
| Flag algoritma | `window_blur_kawase2` (aconfig) — memilih Kawase2, bukan on/off | Sudah dikendalikan modul via `debug.renderengine.blur_algorithm` — **redundan** |
| Samsung | `CoreRune.FW_WINDOW_BLUR_SUPPORTED` / `FW_STACKED_BLUR_SUPPORTED` + `SemFloatingFeature` — kalau `false`, `View.semSetBlurInfo` menolak: *"This model does not support window blur!"* | **Tidak** — field `static` di proses SystemUI, butuh hook in-process (dulu LiveBlur/LSPosed) |

## Goals

- Saat flash dan tiap boot, lapis SurfaceFlinger dipastikan menyala.
- Aplikasi menampilkan status saklar blur dan bisa menyalakannya saat itu juga.

## Non-goals / anti-goals

- Tidak menghidupkan lagi modul LSPosed LiveBlur. Lapis Samsung di luar cakupan.
- Tidak me-restart SurfaceFlinger saat flash — sudah diputuskan: KernelSU sendiri meminta soft reboot, restart ganda hanya menambah satu gangguan UI lagi.
- Tidak menyentuh `window_blur_kawase2` — sudah jadi urusan `debug.renderengine.blur_algorithm`.

## Constraints

- Systemless: hanya menulis di `/data/adb/modules` dan lewat `pm install`.
- Tanpa perintah `su` apa pun tanpa konfirmasi pengguna.
- `ro.*` tidak bisa diubah `setprop`; butuh `resetprop` (KernelSU menyertakannya: `ksud` memuat implementasi Magisk-compatible).
- Build hanya di GitHub Actions, tidak pernah lokal.

## Approaches

Dipilih pengguna: **A + C**.

### A — tambah baris di `system.prop` (dipilih)

```
ro.surface_flinger.supports_background_blur=1
ro.surface_flinger.blur_disabled_by_default=0
debug.renderengine.blur_algorithm=gaussian
```

**Kenapa ini cukup:** KernelSU memuat `system.prop` dengan resetprop pada tahap `post-fs-data`, dan urutan boot adalah `post-fs-data` → `on boot` → `class_start core` → SurfaceFlinger start. SF membaca `supports_background_blur` saat start, jadi ia sudah melihat `1`. Tidak perlu skrip baru.

Baris kedua adalah jaring pengaman untuk ROM yang mengirim `blur_disabled_by_default=true`; kalau ROM tidak membacanya, ia hanya jadi prop yang tidak dipakai — tidak merusak apa pun.

**Ditolak:** `post-fs-data.sh` berisi `resetprop` — redundant, karena `system.prop` sudah dieksekusi di tahap yang sama. Tombol di app tanpa A — blur hanya nyala kalau user menekan tombol.

### C — indikator + tombol (dipilih, digabung ke kartu Apply)

- `BlurStatus` dapat field `blurOn: Boolean`, dibaca dari `getprop ro.surface_flinger.supports_background_blur` — `getprop` tidak butuh root.
- InfoRow baru **"Blur switch"** → `on` / `off` / `—`, dengan tooltip seperti InfoRow lain.
- `applyEnabled` melebar: algoritma berbedan **atau** saklar blur `off`. Jadi tombol Apply tetap aktif walau algoritma sudah cocok, asal blur masih mati.
- `BlurRepo.apply()` menulis kedua prop blur (via `resetprop`) sebelum restart SurfaceFlinger.
- Subtitle kartu Apply mengikuti keadaan; dialog konfirmasi menyebutkan efeknya.

**Ditolak:** kartu + dialog terpisah "Enable blur" — UI dobel yang isinya identik (`resetprop` + restart SF), dan dua dialog konfirmasi untuk satu jenis aksi.

## What's left to the builder

1. **Verifikasi dulu** apakah `resetprop` bisa dipanggil dari shell root (`su -c 'command -v resetprop'`). Kalau tidak ada di PATH, jalur C perlu diganti — A tetap jalan karena `system.prop` dimuat ksud sendiri, bukan lewat PATH.
2. Implementasi A (2 baris) dan C (field + InfoRow + `apply()` + copy).
3. Pastikan assertion systemless di CI tetap lulus — `system.prop` hidup di root ZIP, bukan di bawah `system/`.
4. Update README bagian Install/Features.
5. Tag rilis.
