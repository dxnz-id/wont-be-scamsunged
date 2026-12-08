# Design: buka semua color space profile aplikasi (native)

Tanggal: 2026-12-08 · Status: menunggu persetujuan

## Intent

Blackmagic Camera sudah memuat **11** konstanta di enum `ColorSpaceProfile`;
modul hanya menampilkan 3 (`w`, `x`, `y`) lewat `MENU_PROFILE_FIELDS`. Tujuannya
membuka sisanya supaya pilihan HDR muncul di **menu asli aplikasi** — persist,
session, LUT, dan tag encoder semuanya ditangani aplikasi sendiri, bukan oleh kita.

## Why now

Rec.2020 sudah terbukti bekerja tanpa campur tangan modul: klip C046 (LUT +
mode Rec.2020, profil Rec.709) menghasilkan `nclx pri=9, transfer=18, matrix=9`
dan VUI `bt2020 / arib-std-b67 / bt2020nc`, dengan modul diam total
(`rewrite -> 2` = 0, `interpose pick` = 0). Yang belum ada hanya **pilihan
profilnya sendiri**.

## Goals

- Menu warna menampilkan seluruh 11 profil aplikasi.
- Profil baru tidak pernah menghasilkan rekaman hitam atau gagal.
- Pick non-sRGB mempertahankan perilaku aplikasi apa adanya.

## Non-goals

- **Tidak** menyentuh fabrikasi `android.request.availableColorSpaceProfiles`
  atau `availableDynamicRangeProfiles`. Jalur "buka kameranya" sudah pernah
  dicoba dan ditolak HAL ini: id di luar set yang di-prune memberi
  "Unsupported color space" + preview hitam, dan mengiklankan HLG/HDR10 membuat
  app menyetel parameter dynamic-range session yang gagal di record start
  (`BmdCameraException`). Itu melanggar kontrak kegagalan.
- Tidak menambah konversi GL untuk profil baru. Interpose tetap hanya sRGB (`uMode=1`)
  dan P3 D65 (`uMode=2`); profil lain masuk cabang `else -> releaseDirect()`.
- Tidak mengubah penulisan `color-transfer`. Rewrite ke `2` hanya berjalan saat
  pick === sRGB, jadi pick HDR membiarkan transfer buatan aplikasi (HLG, PQ, log)
  utuh — itu memang yang benar.

## Constraints

- Kontrak kegagalan: setiap kegagahan harus jatuh ke jalur Rec.709 direct,
  tidak pernah ke rekaman hitam/rusak.
- Nama field ter-obfuscasi pin ke build 3.5.1.0044; sudah konvensi modul
  ("re-derive from the dex after an update"). Nama tampilan juga pin ke build,
  jadi keduanya setara dalam hal keawetan.

## Approaches

| | Cara | Keputusan |
|---|---|---|
| **A** | Tambah konstanta yang hilang ke `MENU_PROFILE_FIELDS` | **Dipilih** — satu daftar, semua pemrosesan milik aplikasi, tidak menyentuh fabrikasi kamera |
| B | Fabricate dynamic-range profile + daftarkan id `BT2020_HLG=16` | Ditolak — melanggar kontrak kegagalan (preview hitam / `BmdCameraException`) |
| C | Biarkan; Rec.2020 lewat LUT sudah cukup | Di luar permintaan |

## What changes

Satu tempat: `androidApp/.../Hook.kt`

```kotlin
// sebelum
val MENU_PROFILE_FIELDS = listOf("w", "x", "y")
// sesudah
val MENU_PROFILE_FIELDS = listOf("w", "x", "y", "z", "A", "B", "C", "D", "E", "F", "G")
```

Hasil pembacaan `<clinit>` `ColorSpaceProfile` dari dex (urutan deklarasi):

| Field | Nama tampilan | Nama internal |
|---|---|---|
| `w` | Rec.709 | REC709 |
| `x` | sRGB | SRGB |
| `y` | P3 D65 | P3D65 |
| `z` | P3 D60 | P3D60 |
| `A` | BT.2020 HLG10 | BT2020_HLG10 |
| `B` | Blackmagic Log HDR | BT2020_LOG |
| `C` | Vendor Log HDR | BT2020_VENDOR_LOG |
| `D` | BT.2020 HDR10 | BT2020_HDR10 |
| `E` | BT.2020 HDR10+ | BT2020_HDR10_PLUS |
| `F` | BT.2020 PQ Dolby Vision | BT2020_DOLBY_VISION_PQ |
| `G` | BT.2020 HLG Dolby Vision | BT2020_DOLBY_VISION_HLG |

`P3 D60` ikut disertakan karena itu bagian dari daftar native yang sama
(bukan HDR, tapi satu kelas dengan P3 D65); membuangnya berarti memilih daftar
secara sebagian.

## Downstream — sudah diperiksa, tidak perlu diubah

| Tempat | Perilaku untuk pick baru | Aman? |
|---|---|---|
| `hookColorSpaceMenu` | mengembalikan daftar apa adanya | ✓ |
| `hookColorSpaceSelection` (`allowRec709Write`) | hanya menahan tulisan Rec.709; pick HDR lolos | ✓ |
| revert session (`p0` menulis Rec.709 dari cache) | guard memblokir tulisan itu, pick tetap | ✓ |
| interpose `mode` (`when { srgb→1; p3→2; else→direct }`) | jatuh ke `else` → `releaseDirect()`, sesi direct | ✓ fail-closed |
| `hookEncoderColorTransfer` | rewrite hanya saat `=== srgb`; pick HDR tidak disentuh | ✓ |
| `pickName` | `else -> pick.toString()` → nama internal (`BT2020_HLG10`), bukan label tampilan; hanya teks log | ✓ |
| `pendingPick` / `profileOfEncoderConfig` | membaca apapun; tidak ada asumsi tiga nilai | ✓ |

Jadi satu-satunya hal yang **belum diketahui** adalah perilaku aplikasi sendiri
saat record dengan pick HDR.

## Risiko dan verifikasi

Risiko utama: aplikasi menolak pick HDR saat record start (dulu terlihat sebagai
`BmdCameraException` ketika dynamic-range diiklankan). Itu di luar kendali hook
kita, dan tidak bisa dipastikan tanpa mencoba.

Verifikasi (satu build, matrix manual):

1. Pasang build → menu harus menampilkan 11 entri.
2. Untuk tiap profil baru: rekam klip pendek.
3. Catat: rekaman berhasil? `nclx` + VUI berapa? ada exception di logcat?
4. Entri yang membuat record gagal / preview hitam → **cabut dari daftar**,
   bukan ditambahkan penanganan khusus. Sisanya tetap.

Gagal di tingkat mana pun tidak boleh mengubah jalur Rec.709/sRGB/P3 yang
sudah terbukti — perubahan hanya menambah entri.

## What's left to the builder

- Ubah `MENU_PROFILE_FIELDS`, tambah assert di `tests/hook-registration.sh`
  bahwa 11 field terdaftar dan field yang tidak dikenal tetap membuat hook
  gagal-terpasang (bukan gagal-berjalan).
- CI, lalu instalasi + matrix rekam.
