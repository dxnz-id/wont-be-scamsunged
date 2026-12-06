# Design: Interposisi GL — konversi warna nyata di jalur rekaman

Tanggal: 2026-12-06 · Status: builder check selesai (5 pertanyaan teknis terjawab di bawah), menunggu persetujuan
Baseline: Approach A (`d3ec198`, terverifikasi **tidak mengonversi piksel**) di atas v1.2.0 (`fd943a1`)
Target app: Blackmagic Camera 3.5.1.0044

## Goal / why

Saat user memilih sRGB / Display P3, **piksel rekaman benar-benar dikonversi** — bukan
label saja. Approach A (colorSpace SessionConfiguration) sudah terverifikasi di device:
config sampai ke HAL (dataspace berubah per pick), tapi **piksel tidak berubah**
(sRGB ≡ P3 MAD = lantai noise pada piksel jenuh; user juga melihat "tidak ada bedanya").
Syarat berhenti desain Approach A tercapai → jalur konversi harus disisipkan sendiri.

## Latar — fakta terverifikasi (recon 2026-12-06)

1. **Jalur rekaman tanpa GL.** `d94.run` (setup encoder) → `MediaCodec.createPersistentInputSurface`
   / `nm7.d` → `MediaCodec.configure` + `start` dijalankan **saat setup** (bukan saat record);
   surface langsung jadi output sesi kamera. Tidak ada EGL/GLES/SurfaceTexture di jalur rekaman.
   Camera HAL menulis langsung ke input surface encoder.
2. **App tidak punya kode konversi ColorSpace** — tidak ada `ColorSpace.convert/connect`
   di seluruh dex; `z01.k` hanya memetakan nama→objek ColorSpace untuk keperluan lain.
   Gamma tag (`com.blackmagic-design.camera.gamma`) ditulis muxer dari `BmdMetadata` = label murni.
3. **Codec selalu mengonsumsi input surface.** `dv1.b`/`dv1.c` men-toggle parameter
   `drop-input-frames` (1 saat idle, 0 saat record) → codec start sekali di setup dan
   dequeue terus-menerus → interposisi GL **tidak perlu gating start/stop** (tidak ada
   risiko stall/mati hitam karena antrian penuh).
4. **Sesi selalu di-reconfig saat ganti pick** (termasuk saat sedang rekam — log 13:29:38
   createStream di tengah record) → titik sinkron alami: keputusan interposisi diambil per
   sesi, saat `createCaptureSession`.
5. **Klip uji = HEVC Main 8-bit** (`yuv420p`). App punya label codec "Main 8" dan
   "Main 10 HDR10Plus" di settings → Rec.2020/HLG10 (fase 2) butuh user memilih Main10.
6. **Framework API device (dicek di classes_fw2.dex):**
   - `android.hardware.camera2.params.OutputConfiguration`: `getSurfaceType()`,
     konstanta `SURFACE_TYPE_MEDIA_CODEC`, `getConfiguredSize()`, field `mSurfaces: ArrayList`,
     `getSurface()`, `addSurface`/`removeSurface`, `equals`.
   - `android.hardware.camera2.params.SessionConfiguration`: `getOutputConfigurations()`,
     field `mOutputConfigurations: List`, `mExecutor`, `mStateCallback`, `mInputConfig`, `mSessionType`.
7. **Menu pick** sudah disuntik modul (`MENU_PROFILE_FIELDS = ["w","x","y"]` → enum
   `ColorSpaceProfile`) — mekanisme sama dipakai untuk penambahan profile di fase 2.
8. Hook sedia ada: capture pick di `camera/model/g;->n2` (before) → `@Volatile pendingPick`
   (terbaca dari Room saat cold launch ✓).

## Approaches (dipilih user lewat diskusi)

| # | Approach | Trade-off | Keputusan |
|---|----------|-----------|-----------|
| A | **Interposisi GL di modul**: tukar surface rekaman dengan SurfaceTexture modul; thread GL konversi → tulis ke surface encoder asli | Konversi sungguhan tanpa re-encode; preview tak tersentuh; build terbesar; risiko terhadap keandalan rekaman (dimitigasi fallback aman) | **DIPILIH** |
| B | Skrip ffmpeg luar-app → output ke Download | Nol risiko app; re-encode (kehilangan kualitas), lambat 4K, manual, tidak menempel di alur app | Ditolak |
| C | Terima status quo (revert v1.2.0) | Label saja — tidak memenuhi goal | Ditolak |

Di dalam A, dua sub-keputusan:

- **Identifikasi output rekaman** (berlapis, karena `mSurfaceType` untuk surface codec
  belum diamati runtime — ctor framework tidak menjamin `SURFACE_TYPE_MEDIA_CODEC`):
  1. `getSurfaceType() == SURFACE_TYPE_MEDIA_CODEC` dan tepat satu yang cocok → pakai.
  2. Kalau tidak ada yang cocok: sesi punya tepat 2 output dan `getConfiguredSize()`
     berbeda → pakai yang **lebih besar** (record ≥ preview; tie → skip).
  3. Selain itu → skip + log.
  **Probe wajib**: log satu baris `session output: type=<t> size=<WxH>` untuk SETIAP output
  di SETIAP sesi (selamanya, bukan debug sementara) → kalau dua kunci di atas ternyata
  mati di device, eskalasi = hook `camera/b;->b` (pasangan `Pair<Surface, StreamUseCase>`)
  untuk menangkap identitas surface RECORD dari enum app sendiri (tambahan satu pin versi).
  Jika sebuah sesi punya **≥2 kandidat** (mis. live-stream SDK arashivision ikut aktif) →
  **skip + log** (degradasi aman = 709).
- **Mekanisme tukar surface**: dipilih mutasi in-place `mSurfaces.set(0, surfaceKita)`
  via refleksi (LSPosed bypass hidden-API). Fallback: bangun ulang `SessionConfiguration`
  (konstruktor publik + field `mExecutor`/`mStateCallback` via refleksi). Probe di device
  menentukan mana yang jalan; keduanya gagal → skip + log (aman).

## Non-goals / anti-goals

- **Non-goals (fase ini)**: Rec.2020/HLG10, konversi preview, patch atom `colr`,
  konversi live-stream, perubahan audio, optimasi daya (gating `drop-input-frames`).
- **Anti-goals**: rekaman tidak boleh pernah rusak/hitam karena fitur ini; jalur Rec.709
  harus identik dengan perilaku hari ini; tanpa re-encode; tanpa su baru di luar probe
  yang sudah disetujui; build hanya di GitHub Actions.

## Desain

### 1. Pick capture (dipertahankan)

Hook `camera/model/g;->n2` (before) → baca `g.h.q` → `pendingPick` (sudah ada, tidak diubah).

### 2. Hook `CameraDeviceImpl.createCaptureSession(SessionConfiguration)` (body diganti)

Sebelum delegasi:

1. **Restore dulu**: setiap `OutputConfiguration` yang pernah kita mutasi (dicatat di
   `WeakHashMap<OutputConfiguration, Surface>` berisi surface asli) → `mSurfaces.set(0, asli)`
   bila sesi ini **tidak** akan diinterposi. Ini menutup kasus app memakai ulang objek
   OutputConfiguration lintas sesi (kalau pun tidak, restore = no-op murah).
2. `pendingPick` bukan `x`(sRGB)/`y`(P3 D65) → **tidak ada interposisi** (jalur Rec.709/null
   = persis hari ini; `clearColorSpace`/`setColorSpace` lama dihapus; EGL window surface
   lama **di-destroy dulu** — lihat §3a — sebelum delegasi, supaya koneksi producer
   `API_EGL` di antrian encoder dilepas sebelum camera connect `API_CAMERA`).
3. GL engine belum siap → skip + log (`gl not ready`).
4. Identifikasi output rekaman (berlapis, §Approaches): tepat 1 kandidat & `mSurfaces.size()==1`
   (multi-surface → skip, terlalu ambigu) → `getConfiguredSize()` → W×H;
   `surfaceKita.setDefaultBufferSize(W,H)`; simpan surface asli (target GL);
   `mSurfaces.set(0, surfaceKita)` + catat di WeakHashMap;
   log `interpose pick=<nama> size=<WxH>`. ≥2 kandidat → skip + log.
5. Setiap skip pada pick sRGB/P3 wajib log **satu baris ber-alasan**.

**Kontrak kegagalan (setelah swap sukses) — dua lapis:**

- **Throw sinkron dari framework** (mis. ST ditolak sebagai output record): after-hook
  melihat `param.throwable` → revert `mSurfaces` ke surface asli + **`swapDisabled=true`
  (sticky, seumur percobaan)** + log. Percobaan berikutnya otomatis tanpa swap → kamera
  jalan di jalur 709 (degradasi aman). Throwable dibiarkan lanjut ke app (jalur
  `CameraException` app sudah menanganinya).
- **Gagal asinkron** (`onConfigureFailed`): bungkus `sc.mStateCallback` via
  `setStateCallback` (API publik) dengan wrapper yang mendelegasikan ke callback asli;
  pada kegagalan → revert + sticky disable + log. Pada `onConfigured` → bersihkan state
  pending. Kegagalan tidak pernah menggantung: sesi berikutnya otomatis tanpa swap.

### 3. `RecordInterpose.kt` (file baru — mesin GL)

**3a. Lifecycle surface & konflik koneksi producer (temuan builder check #1):**

Satu antrian BufferQueue hanya boleh punya satu koneksi producer. Selama interposisi
aktif, EGL kita memegang `API_EGL` di antrian encoder. Saat user kembali ke Rec.709,
session berikutnya harus menghubungkan `API_CAMERA` ke antrian yang sama → `-EBUSY`
kalau EGL belum dilepas → kamera gagal start. Aturan lifecycle:

- **Sebelum delegasi sesi TANPA interposisi** (apapun penyebabnya: pick 709, skip, GL
  mati): sinkron di thread GL (latch dari thread pemanggil) → `eglMakeCurrent(NO_SURFACE)`
  + `eglDestroySurface` → producer bebas → baru delegasi. Jika surface memang belum
  pernah dibuat → no-op.
- **Saat beralih ke interposisi** (709 → sRGB/P3): sesi lama (kamera → encoder langsung)
  masih memegang `API_CAMERA` di antrian encoder ketika before-hook berjalan →
  **EGL window surface dibuat tertunda: pada frame pertama yang tiba di SurfaceTexture**
  (frame hanya datang setelah sesi baru terkonfigurasi = sesi lama sudah teardown =
  kamera sudah lepas dari antrian encoder). Kalau `eglCreateWindowSurface` tetap gagal
  (EBUSY transient) → retry pada frame berikutnya, rate-limited + log.
- **Saling menutup**: interposisi → interposisi (ganti pick sRGB↔P3): EGL dipertahankan
  (kamera tidak pernah menyentuh antrian encoder di sesi ini), sesi baru pakai ST yang
  sama → tanpa aksi.
- **Kematian GL thread**: blok `finally` di loop selalu menghancurkan EGL window surface
  → producer dilepas → tidak pernah meninggalkan koneksi nyangkut yang memblokir kamera.
- Jika EGL belum siap saat frame pertama tiba: render dilewati (frame di-drop, codec
  tetap mengonsumsi antrian sendiri lewat `drop-input-frames`) + log; retry dibatasi →
  kalau EGL permanen gagal di sesi ini, sesi berikutnya (reconfig) evaluasi ulang.

**3b. Mesin:**

- **Init lazy** pada percobaan swap pertama: `HandlerThread` + EGL display/context
  (GLES2 kompatibel) + program shader. Gagal → tandai tidak siap (swap dilewati, aman).
- **SurfaceTexture** dibuat di thread GL; `setDefaultBufferSize(W,H)` dipanggil di
  before-hook sesi (ukuran dari `getConfiguredSize()`).
- **Loop frame**: `onFrameAvailable` → latch → `updateTexImage` → `getTimestamp` →
  draw (sampling `samplerExternalOES`) → `eglPresentationTimeANDROID(ts)` → `swapBuffers`.
  Timestamp kamera dipertahankan → sinkron A/V tidak berubah. Frame tertinggal
  di-hapus `updateTexImage` (latency terbatas ~1–2 frame). Try/catch per frame;
  kematian thread → log + engine ditandai tidak siap → re-init di reconfig berikutnya.
- **Shader (analitik, ~30 baris GLSL)**: decode EOTF BT.709 → `mat3` (identitas untuk sRGB;
  matriks 709→P3 D65 untuk P3) → encode kurva sRGB (Display P3 memakai transfer sRGB).
  Uniform `uMode` = 0/1/2. Tanpa LUT (pow analitik presisi, tanpa kuantisasi 8-bit).
- **Pick dibaca per sesi** dari `pendingPick` (konsisten dengan keputusan swap).

### 4. Pembersihan Approach A

Hapus body colorSpace di hook `createCaptureSession` (titik hook dipakai ulang untuk
interposisi), hapus konstanta `Named.SRGB/DISPLAY_P3` + log `applyColorSpace`.
**Pertahankan**: guard v1.2.0, injeksi menu, capture pick `n2`, `readField`.

### 5. Teks log (tag `WontBeScamsunged`)

- `interpose pick=sRGB size=3840x2160` / `interpose pick=P3 D65 size=...`
- `interpose skip: <reason>` (gl not ready / no media codec output / ambiguous / swap failed)
- `gl ready` / `gl thread died: <e>` / `gl frame error: <e>` (rate-limited)

## Verifikasi (on-device, iterasi)

**Ujian penerimaan = model prediktif, bukan hanya A/B mentah** (lubang builder check #3:
konversi sRGB hanya transfer → di 8-bit pergeseran mid-tone ~1–2 LSB, bisa ≈ lantai noise;
dan A/B mentah tidak mendeteksi flip/matriks salah):

1. **Rekam 4 klip scene statis** (dipakukan, jangan digenggam): Rec.709 (baseline),
   Rec.709 + interposisi identity (`uMode=0`, force lewat flag debug), sRGB, P3.
2. **Model prediktif (python, offline)**: dari klip 709 → piksel statis jenuh →
   `decode_709 → (matriks identitas|709→P3) → encode_srgb` → bandingkan dengan klip
   sRGB/P3 aktual pada piksel yang sama. **Syarat: MAD aktual-vs-prediksi ≈ MAD
   baseline 709-vs-709** (lantai noise rekaman). Salah orientasi/matriks/range →
   prediksi meleset besar → ketahuan.
3. **Identity `uMode=0` vs baseline 709**: MAD ≈ lantai → membuktikan jalur transport
   (ST → shader → encoder) tidak mengubah piksel sama sekali sebelum konversi diaktifkan.
   Ini phase pertama yang WAJIB lulus sebelum menguji sRGB/P3.
4. **Kalibrasi asumsi sumber (temuan #4)**: kalau model di poin 2 meleset sistematis
   (bukan acak) → asumsi range/matrix sumber salah (mis. full vs limited range) →
   kalibrasi konstanta shader terhadap data, ulangi. `colr=bt709` pada semua klip + log
   `createStream ... colorSpace -1` (dataspace default) = bukti awal, model = bukti final.
5. **Pendukung (bukan penerimaan utama)**: MAD terukur sRGB-vs-709 dan P3-vs-709 pada
   piksel jenuh statis harus ≥ lantai; P3-vs-sRGB jelas berbeda.
6. Logcat: baris interpose muncul saat pick sRGB/P3, tidak muncul saat Rec.709;
   setiap skip ber-alasan; tidak ada `gl thread died` selama uji.
7. Preview secara visual tidak berubah; record start/stop normal; cek singkat A/V sync
   (klip 4 dtk, amati audio mulai/akhir).
8. `bash tests/hook-registration.sh` PASS (assert lama soal colorSpace diganti assert baru:
   `n2` capture, body interposisi `mSurfaces`/identifikasi, keberadaan
   `RecordInterpose` + string shader; guard/menu tetap).
9. Rollback bila kamera gagal start / preview hitam / rekaman rusak: hapus
   `RecordInterpose.kt` + kembalikan body hook jadi no-op (guard v1.2.0 tidak tersentuh).

## Risiko & mitigasi

| Risiko | Mitigasi |
|--------|----------|
| **Konflik koneksi producer BufferQueue** (EGL masih memegang `API_EGL` saat kamera mau `API_CAMERA` → sesi gagal setelah toggle pick) | lifecycle §3a: destroy EGL sinkron sebelum delegasi sesi non-interposisi; pembuatan EGL tertunda ke frame pertama; `finally` selalu melepas producer |
| **Framework menolak ST sebagai output record** (throw sinkron / `onConfigureFailed` asinkron) | kontrak 2 lapis §2: revert + `swapDisabled` sticky → sesi berikutnya otomatis jalur 709; throwable diteruskan ke jalur `CameraException` app |
| GL thread mati di tengah record → frame berhenti | try/catch per frame; kematian → log + self-heal di reconfig berikutnya; rollback = cabut file |
| Refleksi `mSurfaces` ditolak/divalidasi framework | probe; fallback bangun ulang SessionConfiguration; gagal → skip + log (rekaman tetap 709, tidak pernah rusak) |
| Identifikasi output salah (mSurfaces berisi ST tapi stream-nya preview) | strategi berlapis + probe log per output tiap sesi; ambigu → skip; kalau kunci mati → eskalasi hook `camera/b;->b` |
| Objek OutputConfiguration dipakai ulang lintas sesi → mutasi nyangkut ke jalur 709 | WeakHashMap catat surface asli; restore di before-hook sesi non-interposisi |
| Asumsi sumber (BT.709 limited) meleset → konversi salah rasa | ujian model prediktif + kalibrasi konstanta shader (§Verifikasi 4); identity `uMode=0` memisahkan kegagalan transport vs warna |
| Daya/thermal: blit 4K terus-menerus saat pick sRGB/P3 (termasuk idle) | pantau saat uji; optimasi gating `drop-input-frames` = fase lanjutan (tidak fase 1) |
| `colr` tetap bt709 (piksel P3 tertandai 709) | diketahui; gamma tag = label benar; patch atom colr = fase 3 |
| Update app mematikan pin nama (`n2`, `g.h.q`) | pola `shortcut:` yang sudah diterima; hook baru memakai API framework yang stabil (lebih sedikit pin baru) |
| Live stream aktif → ≥2 kandidat output | skip + log (aman) |

## Rollback

Hapus `RecordInterpose.kt` + pemanggilnya + kembalikan body `createCaptureSession` jadi
tanpa interposisi; hapus assert baru di `tests/hook-registration.sh`. Guard v1.2.0 dan
injeksi menu tidak diubah.

## Fase 2/3 (tidak dibangun sekarang)

- **Fase 2 — Rec.2020**: tambah konstanta enum `A` (BT.2020 HLG10) ke `MENU_PROFILE_FIELDS`;
  shader + matriks 709→2020 + kurva HLG (data-driven, tinggal koefisien); catatan Main10
  untuk user (klip sekarang Main 8 → HLG di 8-bit = banding). Profile enum app tidak punya
  "Rec.2020 SDR" murni — jalurnya via `A`.
- **Fase 3 (opsional)**: patch byte atom `colr` nclx pasca-record; gating `drop-input-frames`.

## Jawaban atas 5 pertanyaan builder check

1. **Konflik koneksi producer BufferQueue** → ya, nyata; diselesaikan oleh lifecycle §3a
   (destroy sinkron sebelum sesi non-interposisi; pembuatan EGL tertunda ke frame pertama;
   `finally` melepas producer saat kematian thread).
2. **Setelah swap sukses, framework boleh gagal** → kontrak 2 lapis §2 (revert +
   `swapDisabled` sticky pada throw sinkron maupun `onConfigureFailed` asinkron via
   wrapper `mStateCallback`); degradasi = sesi berikutnya jalur 709, tidak pernah gantung.
3. **Ujian A/B mentah bocor** → penerimaan utama diganti model prediktif + klip identity
   `uMode=0` (§Verifikasi 2–3); MAD mentah jadi pendukung.
4. **Asumsi encoding sumber belum terbukti** → kalibrasi terhadap model prediktif
   (§Verifikasi 4); `colr=bt709` + dataspace log = bukti awal, model = bukti final.
5. **`SURFACE_TYPE_MEDIA_CODEC` belum pernah diamati** → identifikasi berlapis + probe
   log per output tiap sesi + jalur eskalasi hook `camera/b;->b` (§Approaches).

## Yang diserahkan ke builder

Implementasi detail yang tidak mengubah bentuk build: kode shader GLSL dan konstanta
matriks, mekanisme latch/lock antara thread pemanggil dan thread GL, wording log,
daftar assert tes, urutan probe pertama di device (identifikasi output → mekanisme tukar
→ identity mode → konversi).
