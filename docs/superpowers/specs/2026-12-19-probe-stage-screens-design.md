# RawProbe: layar per tahap

Tanggal: 2026-12-19
Status: menunggu persetujuan

## Intent

Keluhan user, verbatim:

1. "app raw probe kurang intuitif, sulit dipahami, gw ga ngerti dia lagi apa"
2. "kalo nguji kasih lihat juga lah apa yang ditangkap"
3. "kan lu bisa show hasilnya dan kasih tau apakah lanjut atau dijalankan ulang"

Layar sekarang: satu `TextView` monospace 11sp dalam `ScrollView`, auto-scroll ke
bawah, isi log yang terus bertambah selama 90–140 detik. Tidak ada posisi tahap,
tidak ada gambar, tidak ada verdict, tidak ada cara mengulang. `step(label)`
memiliki label (`codecs`, `cameraQuery`, `bandwidth`) tetapi hanya dicetak saat
gagal.

## Stack

Jetpack Compose + Material 3, keputusan user. Pola dan kombinasi versinya sudah
ada di repo ini dan sudah terbukti jalan di CI:

- `androidApp/build.gradle.kts` memakai `buildFeatures { compose = true }`,
  `composeOptions { kotlinCompilerExtensionVersion = "1.5.10" }`, lalu
  `platform(libs.compose.bom)` = `2024.02.02`, `compose.ui`,
  `compose.material3`, `activity-compose` = `1.8.2`.
- `probe/settings.gradle.kts` berdiri sendiri dan tidak punya version catalog
  (catalog root di `gradle/libs.versions.toml` tidak terbaca dari situ), jadi
  probe harus menulis koordinat versi eksplisit — sama seperti plugin-nya yang
  sekarang sudah `id(...) version "8.2.0"` alih-alih `alias(...)`.
- `MainActivity` probe pindah ke `ComponentActivity` + `setContent`, mengikuti
  bentuk `androidApp/MainActivity.kt`, termasuk pemilihan `colorScheme` dinamis
  di SDK 31+.
- Manifest probe berubah dari `android:theme="@android:style/Theme.Material.Light"`
  (theme ini punya ActionBar) ke `@android:style/Theme.Material.Light.NoActionBar`
  — bentuk yang sudah dipakai `androidApp` lewat `Theme.WontBeScamsunged`.
  Tanpa perubahan ini Compose tumpang tindih dengan ActionBar framework.

Konsekuensi yang diterima: APK membesar (Compose runtime tanpa minify), waktu
build CI bertambah karena mengunduh artefak Compose.

## Goals

- Layar selalu menjawab tiga hal: tahap berapa, sedang apa, hasilnya apa.
- Menampilkan frame yang benar-benar ditangkap.
- Di akhir run: verdict ULANGI / SELESAI, plus cara mengulang.
- Angka pengukuran tidak berubah dari run sebelumnya.

## Non-goals

- Tanpa progress bar, preview hidup, animasi transisi, penomoran ulang header.
- Tanpa fragment / navigation framework / activity tambahan.
- Tanpa thumbnail di tahap `codecs` dan `bandwidth` (bukan tes kamera).
- Tanpa perubahan isi atau format file `rawprobe-*.txt`.
- Tanpa komentar di kode (permintaan user, berlaku sepanjang proyek).

## Constraints

1. Tidak ada byte frame yang ditulis ke disk. `ImageReader` ditutup seketika;
   hanya bitmap RAM yang boleh disimpan, frame lama di-recycle.
2. Integritas pengukuran: tidak menambah output stream; menyampel maksimal satu
   frame per tahap; penghitung `consumed`, `halFrames`, `starved` tidak tersentuh.
3. `tests/*.sh` dijalankan sebelum compile dan meng-grep literal di
   `MainActivity.kt`. Bentuk literal yang tidak boleh berubah:
   `private fun testExposureAcceptance`, `testExposureAcceptance {`,
   `GAGAL $label`, `GAGAL exposure`, `finishUp()`, `DITOLAK HAL`,
   `tidak ada callback`, `SENSOR_INFO_MAX_FRAME_DURATION`,
   `getOutputMinFrameDuration`, `CaptureRequest.SENSOR_FRAME_DURATION`,
   `result.get(CaptureResult.SENSOR_EXPOSURE_TIME)`, `private fun meanY`,
   `step("codecs")`.
4. Build hanya di GitHub Actions; tidak pernah compile di ponsel.
5. Perubahan sesingkat mungkin yang menyelesaikan masalah.
6. `tests/probe-no-getkeys.sh` melarang `.keys` dan `getKeys(` di seluruh
   `MainActivity.kt`, dan karena komentar sudah dihapus semua baris ikut
   diperiksa. Kode Compose tidak boleh memakai keduanya.

## Approaches

**A. Header status + panel verdict di atas log yang sama** (usulan pertama).
Murah, tetapi tidak menjawab keluhan 1: layar tetap menampilkan seluruh riwayat
sehingga posisi dan konteks bercampur.

**B. Satu tahap satu layar, lanjut otomatis, thumbnail semua tahap kamera.**
DIPILIH. Layar hanya menampilkan tahap berjalan; `sb` tetap utuh untuk file.

**C. Satu tahap satu layar, tetapi butuh ketuk "Lanjut".** Ditolak: run menjadi
tujuh kali lebih lama, jeda manusia di antara pengukuran mengubah thermal dan
timing, sehingga angka tidak lagi dibandingkan dengan run lama.

**Thumbnail: hanya tahap eksposur** vs **semua tahap kamera, frame pertama
saja**. Dipilih yang kedua, dengan syarat guard one-shot dan `close()` dalam
`finally`. Kriteria mundur: bila angka fps bergeser setelah dijalankan, kembali
ke tahap eksposur saja.

**Preview hidup** (ditempel ke sesi uji atau sesi terpisah sebelum pengukuran)
ditolak: menambah output stream dapat memindahkan mode sensor dan mengubah
angka.

## Decided how

1. **Bingkai tahap.** Tambah `stageStart` yang menandai `sb.length` di awal
   tahap. `render()` menampilkan `sb.substring(stageStart) + extra`. `sb` tidak
   tersentuh sehingga `save(sb.toString())` tetap utuh. Satu-satunya pemanggil
   `extra` non-kosong adalah `finishUp()`; signature tidak berubah.

2. **Total tahap** = `4 + rawIds.size` — `codecs`, `cameraQuery`, N tahap RAW,
   eksposur, bandwidth. Di perangkat ini N = 3 sehingga 7. Angka harus dihitung,
   tidak boleh ditulis tetap.

3. **Isi layar tahap:** `TAHAP n DARI M` + timer berjalan, judul tahap berbahasa
   manusia, thumbnail (untuk tahap kamera), metrik tahap itu, satu baris verdict
   per tahap.

4. **Thumbnail.** Sekali per tahap kamera, frame pertama saja:
   - RAW: di listener `testRawSustained`, sebelum `img.close()` (baris 229).
   - Eksposur: di listener `testExposureAcceptance`, sebelum `img.close()`
     (baris 434).
   - Disampel langsung menjadi bitmap abu-abu ~320×240 dari plane Y/bayer,
     tanpa demosaic penuh, tanpa alokasi sebesar frame.
   - `img.close()` dipindah ke `finally`. `catch` baris 233 sekarang kosong, sehingga
     exception saat sampling akan melewatkan `close()` dan membocorkan buffer.
   - Guard one-shot wajib: bila sampling berjalan di tiap frame, antrean
     `maxImages=4` (baris 221) bisa habis dan `starved` (baris 231) naik,
     merusak angka.

5. **Verdict.** Deterministik, dibaca dari `sb` yang sudah ada:

   | Kondisi | Hasil |
   |---|---|
   | ada `GAGAL` (tanpa spasi, mencakup `configure sesi … GAGAL`), `DITOLAK HAL`, `error=`, `tidak ada callback`, `gagal`, `butuh API 29+`, atau baris `berhenti:` apa pun | **ULANGI** |
   | 4 baris `luma=` hampir identik dan di bawah ~5 dengan `dilapor == minta`, atau ada `luma=tidak ada` | **ULANGI — adegan gelap** |
   | `thermal` sesudah > sebelum (abaikan nilai -1 saat SDK < 29), atau `starved` > 0, atau `gagal` > 0 | **SELESAI, ada catatan** |
   | selainnya | **SELESAI** |

   Baris `berhenti:` selalu berarti berhenti tidak normal: `selesai("")` tidak
   mencetak apa pun, jadi keberadaannya sudah menjadi penanda.

6. **Tombol Ulangi.** Reset `sb`, `stageStart`, `persisted`, `started`, lalu
   `handler.removeCallbacksAndMessages(null)` dan `runAll(true)`.
   - Tombol hanya aktif setelah `finishUp()`, tidak di tengah jalan. Alasan:
     sesi, device, dan reader bersifat lokal per tahap, sehingga reset di tengah
     jalan menyisakan kamera terbuka dan `openCamera` run kedua kena
     `ERROR_CAMERA_IN_USE` (baris 349).
   - `onStop()` (baris 622) memanggil `finishUp()` saat `!persisted`; bila
     `persisted` sudah di-reset sementara aplikasi masuk latar belakang, log
     parsial tertulis dan `finishUp()` run kedua dilewati guard `persisted`.

7. **Layar akhir:** ringkasan seluruh tahap, verdict akhir, tombol Ulangi.

8. **Lapisan UI.** Satu composable `ProbeScreen()` di dalam
   `MaterialTheme(colorScheme)`. State yang berubah: `sb` (StringBuilder, tidak
   ditampilkan langsung), `stageStart`, `stageIndex`, `stageTotal`,
   `stageTitle`, `elapsed`, `thumbnail: Bitmap?`, `stageVerdict`, `finished`,
   `finalVerdict`. `render()` hanya menulis ke state teks. Teks dibungkus
   `Column(Modifier.verticalScroll(...))` dengan scroll ke bawah setiap teks
   berubah — perilaku yang sama seperti auto-scroll `TextView` sekarang, tanpa
   `LazyColumn` per baris. Tombol Ulangi memakai `Button` Material 3.

## Risiko terbuka

- Run kedua belum pernah diuji. Ini kegagalan yang paling mungkin.
- Sampling thumbnail adalah pekerjaan tambahan di jendela 20 detik; aman hanya
  bila benar-benar sekali per tahap.
- Compose adalah build dependency baru untuk `probe/`. Kombinasinya sudah
  terbukti di `androidApp` (AGP 8.2.0, Kotlin 1.9.22, compiler 1.5.10, BOM
  2024.02.02), tetapi `probe/` membangunnya untuk pertama kalinya — kegagalan
  pertama kali paling mungkin terjadi di CI, bukan di ponsel.

## What's left to the builder

- Urutan implementasi dan tes regresi baru untuk blok verdict, tanpa mengubah
  literal yang sudah di-grep.
- Keputusan mundur thumbnail (lihat Approaches) bila angka fps bergeser.
