package com.dxnz.rawprobe

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Typeface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Probe mentah untuk lima pertanyaan: ukuran/laju RAW, daya tahan RAW,
 * format warna encoder, bandwidth RAM, dan apakah HAL menerima eksposur
 * manual di luar 0,1 s yang diiklankan. Semua hasil dicetak ke logcat
 * (tag RawProbe) dan disimpan sebagai teks di /sdcard/Download.
 *
 * Tidak ada byte frame yang ditulis ke disk: ImageReader langsung di-close.
 */
class MainActivity : Activity() {

    companion object {
        private const val TAG = "RawProbe"
        private const val RC_CAMERA = 1

        // Per kamera supaya ketiganya muat dalam satu run — total ±60 detik,
        // sama seperti durasi tunggal pada run sebelumnya.
        private const val DETIK_PER_KAMERA = 20L
    }

    private val sb = StringBuilder()
    private lateinit var tv: TextView
    private lateinit var scroll: ScrollView
    private lateinit var handler: Handler
    private var thread: HandlerThread? = null
    private var persisted = false
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tv = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(24, 24, 24, 24)
        }
        // Seperti Termux: teks bertambah ke bawah dan tampilan selalu menempel
        // di baris terakhir. Tanpa ini TextView biasa menampilkan bagian atas,
        // sehingga progres tidak pernah terlihat.
        scroll = ScrollView(this).apply {
            addView(tv)
            isFillViewport = true
        }
        setContentView(scroll)
        thread = HandlerThread("probe").also { it.start() }
        handler = Handler(thread!!.looper)

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            runAll(true)
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), RC_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode != RC_CAMERA) return
        runAll(grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
    }

    private fun runAll(hasCameraPermission: Boolean) {
        started = true
        log("=== RAW PROBE ===")
        log("device=${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT}")
        log("camera permission=$hasCameraPermission")

        step("codecs") { testCodecs() }
        step("cameraQuery") { testCameraQuery() }

        if (hasCameraPermission) {
            // Semua kamera, bukan hanya yang pertama: butir 1 menanyakan laju
            // RAW per kamera, dan angka lama dari metode AE tidak bisa
            // dipercaya — kamera 1 berubah 4× antar run dalam kondisi sama.
            val rawIds = rawCameras()
            if (rawIds.isEmpty()) log("tidak ada kamera yang mengekspos RAW_SENSOR")

            // Berantai, bukan hanya kamera pertama: butir 1 menanyakan laju RAW
            // per kamera, dan satu kegagalan tidak boleh menggugurkan sisanya.
            fun jalankan(i: Int) {
                if (i >= rawIds.size) {
                    // Penerimaan eksposur memakai kamera, jadi diajukan setelah
                    // rantai RAW selesai. Kalau langkah ini mati sebelum kamera
                    // terbuka, rantai tetap harus mencapai finishUp — tanpa itu
                    // seluruh hasil run hilang begitu aplikasi ditutup.
                    fun akhir() {
                        step("bandwidth") { testBandwidth() }
                        finishUp()
                    }
                    try {
                        testExposureAcceptance { akhir() }
                    } catch (t: Throwable) {
                        log("  GAGAL exposure: $t")
                        akhir()
                    }
                    return
                }
                try {
                    testRawSustained(rawIds[i], DETIK_PER_KAMERA) {
                        // device.close() bersifat asinkron. Membuka kamera
                        // berikutnya seketika bisa kena ERROR_CAMERA_IN_USE, dan
                        // karena rantainya berantai, satu kegagalan seperti itu
                        // akan menjatuhkan ketiga kamera sekaligus.
                        handler.postDelayed({ jalankan(i + 1) }, 700)
                    }
                } catch (t: Throwable) {
                    log("  GAGAL rawSustained kamera ${rawIds[i]}: $t")
                    jalankan(i + 1)
                }
            }
            jalankan(0)
        } else {
            log("RAW test dilewati: izin CAMERA tidak diberikan")
            step("bandwidth") { testBandwidth() }
            finishUp()
        }
    }

    /** Satu tes gagal tidak boleh menggugurkan tes lain, apalagi menutup aplikasinya. */
    private fun step(label: String, body: () -> Unit) {
        try {
            body()
        } catch (t: Throwable) {
            log("  GAGAL $label: $t")
        }
    }

    // ---------------------------------------------------------------- butir 3

    private fun testCodecs() {
        val colorNames = constMap(MediaCodecInfo.CodecCapabilities::class.java, "COLOR_Format")
        val hevcProfiles = constMap(MediaCodecInfo.CodecProfileLevel::class.java, "HEVCProfile")
        val avcProfiles = constMap(MediaCodecInfo.CodecProfileLevel::class.java, "AVCProfile")

        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        log("")
        log("== 3a. MediaCodecList: ${list.codecInfos.size} codec ==")
        for (info in list.codecInfos) {
            if (!info.isEncoder) continue
            val mime = info.supportedTypes.firstOrNull { it == "video/hevc" || it == "video/avc" } ?: continue
            val caps = info.getCapabilitiesForType(mime)
            val names = if (mime == "video/hevc") hevcProfiles else avcProfiles
            val hw = if (Build.VERSION.SDK_INT >= 29) " hw=${info.isHardwareAccelerated}" else ""
            log("  ${info.name} [$mime]$hw")
            log("    colorFormats: ${caps.colorFormats.joinToString { "$it=${colorNames[it] ?: "?"}" }}")
            log("    profileLevels: ${caps.profileLevels.joinToString { "${names[it.profile] ?: it.profile}@${it.level}" }}")
        }
    }

    // ---------------------------------------------------------------- butir 1

    private fun testCameraQuery() {
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        log("")
        log("== 1. CameraCharacteristics + StreamConfigurationMap ==")
        for (id in cm.cameraIdList) {
            val ch = cm.getCameraCharacteristics(id)
            log("  camera $id hwLevel=${ch.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)}" +
                    " facing=${ch.get(CameraCharacteristics.LENS_FACING)}")

            // Jangan pakai ch.keys(): di perangkat ini getKeys() melempar
            // "IllegalArgumentException: sizes was empty" lewat MandatoryStreamCombination.
            // Nilai dynamicRangeProfiles/colorSpaceProfiles sudah ada di
            // device_camera_info, jadi tidak perlu dibaca ulang.

            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
            for (fmt in map.outputFormats) {
                val sizes = map.getOutputSizes(fmt) ?: continue
                val interesting = fmt == ImageFormat.RAW_SENSOR ||
                        fmt == ImageFormat.PRIVATE ||
                        fmt == ImageFormat.YUV_420_888
                if (!interesting) continue
                log("    format=$fmt (${sizes.size} ukuran)")
                if (fmt == ImageFormat.RAW_SENSOR) {
                    for (s in sizes) {
                        val minD = map.getOutputMinFrameDuration(fmt, s)
                        val stall = map.getOutputStallDuration(fmt, s)
                        val fps = if (minD > 0) 1e9 / minD else 0.0
                        log("      ${s.width}x${s.height}  minFrameDur=${minD}ns" +
                                "  maxFps=${f(fps)}  stall=${stall}ns")
                    }
                } else {
                    log("      ${sizes.joinToString { "${it.width}x${it.height}" }}")
                }
            }
            val hs = map.highSpeedVideoSizes
            val hf = map.highSpeedVideoFpsRanges
            log("    highSpeedSizes=${hs?.joinToString { "${it.width}x${it.height}" }}")
            log("    highSpeedFps=${hf?.joinToString { "${it.lower}-${it.upper}" }}")
        }
    }

    // ---------------------------------------------------------------- butir 2

    /** Kamera yang benar-benar mengekspos RAW_SENSOR — cam3 di perangkat ini tidak. */
    private fun rawCameras(): List<String> {
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        return cm.cameraIdList.filter { id ->
            val map = cm.getCameraCharacteristics(id)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.isNotEmpty() == true
        }
    }

    private fun testRawSustained(id: String, seconds: Long, done: () -> Unit) {
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        val ch = cm.getCameraCharacteristics(id)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR)
        if (sizes == null || sizes.isEmpty()) {
            log("RAW_SENSOR: tidak ada ukuran di kamera $id"); done(); return
        }
        val size = sizes.maxByOrNull { it.width.toLong() * it.height }!!
        val fpsRanges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        val bestFps = fpsRanges?.maxByOrNull { it.upper }

        // Shutter tetap lebih baik daripada memilih laju AE: range fps tetap
        // masih menyisakan AE bebas menukar laju frame dengan eksposur, sehingga
        // fps terukur mencampur batas sensor dengan cahaya ruangan. Dengan AE
        // dimatikan dan eksposur dipaksa ke nilai terpendek, yang tersisa murni
        // kecepatan baca sensor — dan gambarnya tidak relevan karena kita hanya
        // menghitung frame, tidak pernah melihat isinya.
        val expRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)

        log("")
        log("== 2. RAW ${seconds}s: kamera=$id ${size.width}x${size.height} ==")
        log("  AE fps range tersedia=${fpsRanges?.joinToString { "${it.lower}-${it.upper}" }}")

        // 4 buffer, bukan 2: dengan 2, HAL bisa berhenti menulis kalau kita
        // lambat mengembalikan buffer, sehingga 16.1 fps bisa jadi batas kita
        // dan bukan batas sensor. Naik ke 4 memisahkan dua kemungkinan itu.
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.RAW_SENSOR, 4)
        var consumed = 0
        var starved = 0
        reader.setOnImageAvailableListener({ r ->
            try {
                val img = r.acquireNextImage()
                if (img != null) {
                    consumed++
                    img.close()
                } else {
                    starved++
                }
            } catch (e: Exception) {
                // reader sudah ditutup saat listener ini masih terkirim; bukan kegagalan tes
            }
        }, handler)

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val thermal0 = thermalStatus(pm)

        var halFrames = 0
        var failed = 0
        var lost = 0
        var startNs = 0L
        var stopped = false
        var session: CameraCaptureSession? = null
        var device: CameraDevice? = null

        fun stop(msg: String) {
            if (stopped) return
            stopped = true
            log("  berhenti: $msg")
            try { session?.stopRepeating() } catch (e: Exception) { Log.w(TAG, "stopRepeating", e) }
            try { session?.close() } catch (e: Exception) { Log.w(TAG, "session.close", e) }
            try { device?.close() } catch (e: Exception) { Log.w(TAG, "device.close", e) }
            try { reader.close() } catch (e: Exception) { Log.w(TAG, "reader.close", e) }

            if (startNs == 0L) {
                done(); return
            }
            val secs = (System.nanoTime() - startNs) / 1e9
            if (secs <= 0.0) { done(); return }
            log("  elapsed=${f(secs)}s")
            log("  HAL selesai   : $halFrames frame  = ${f(halFrames / secs)} fps")
            log("  ImageReader   : $consumed frame  = ${f(consumed / secs)} fps  (starved=$starved)")
            log("  gagal         : onCaptureFailed=$failed  onCaptureBufferLost=$lost")
            log("  thermal       : sebelum=$thermal0 sesudah=${thermalStatus(pm)}")
            done()
        }

        val cb = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(s: CameraCaptureSession, req: CaptureRequest, result: TotalCaptureResult) {
                halFrames++
            }

            override fun onCaptureFailed(s: CameraCaptureSession, req: CaptureRequest, failure: CaptureFailure) {
                failed++
            }

            override fun onCaptureBufferLost(s: CameraCaptureSession, req: CaptureRequest, target: Surface, frameNumber: Long) {
                lost++
            }
        }

        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    try {
                        camera.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                session = s
                                try {
                                    val b = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                    b.addTarget(reader.surface)
                                    if (expRange != null) {
                                        b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                                        b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, expRange.lower)
                                    } else if (bestFps != null) {
                                        @Suppress("UNCHECKED_CAST")
                                        b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, bestFps as android.util.Range<Int>)
                                    }
                                    startNs = System.nanoTime()
                                    s.setRepeatingRequest(b.build(), cb, handler)
                                } catch (e: Exception) {
                                    log("  setRepeatingRequest gagal: $e")
                                    stop("repeating gagal")
                                    return
                                }
                                val mode = if (expRange != null) {
                                    "shutter tetap ${expRange.lower}ns (AE mati)"
                                } else {
                                    "targetFps=${bestFps?.lower}-${bestFps?.upper}"
                                }
                                log("  repeating jalan, mode=$mode, " +
                                        "durasi ${seconds}s (tanpa tulis disk)")
                                handler.postDelayed({ stop("batas waktu") }, seconds * 1000)
                                // Tanpa detak ini layar diam penuh dan terlihat macet.
                                // Thermal ikut dicetak: pada run 2 perangkat sudah
                                // MODERATE sebelum tes dimulai, dan itu mengacaukan
                                // hasilnya sehingga tidak bisa disimpulkan apa-apa.
                                for (ke in 1 until (seconds / 10).toInt()) {
                                    handler.postDelayed({
                                        if (!stopped) {
                                            val secs = (System.nanoTime() - startNs) / 1e9
                                            val fps = if (secs > 0) f(halFrames / secs) else "?"
                                            log("  ... ${ke * 10}s  HAL=$halFrames frame  $fps fps  thermal=${thermalStatus(pm)}")
                                        }
                                    }, ke * 10_000L)
                                }
                            }

                            override fun onConfigureFailed(s: CameraCaptureSession) {
                                log("  configure sesi RAW GAGAL")
                                stop("sesi gagal")
                            }
                        }, handler)
                    } catch (t: Throwable) {
                        log("  createCaptureSession gagal: $t")
                        stop("sesi gagal dibuat")
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    stop("kamera terputus")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    val why = when (error) {
                        1 -> "ERROR_CAMERA_IN_USE — kamera dipakai aplikasi lain"
                        2 -> "ERROR_MAX_CAMERAS_IN_USE — kuota kamera penuh"
                        3 -> "ERROR_CAMERA_DISABLED — dinonaktifkan kebijakan (aplikasi di latar belakang / sakelar privasi)"
                        4 -> "ERROR_CAMERA_DEVICE — perangkat kamera mengalami kegagalan fatal"
                        5 -> "ERROR_CAMERA_SERVICE — layanan kamera mati"
                        else -> "kode tidak dikenal"
                    }
                    log("  openCamera error=$error ($why)")
                    stop("buka kamera gagal")
                }
            }, handler)
        } catch (e: Exception) {
            log("  openCamera lempar: $e")
            stop("exception")
        }
    }

    // ---------------------------------------------------------------- butir 4

    private fun testBandwidth() {
        log("")
        log("== 4. Bandwidth RAM (CPU memcpy) ==")
        try {
            // 128MB memicu OOM: heap default 256MB dan setelah tes RAW tersisa
            // sekitar 125MB. 32MB tetap jauh melebihi L3, jadi angkanya tetap
            // DRAM, bukan cache.
            val n = 32 * 1024 * 1024
            val a = ByteArray(n)
            val b = ByteArray(n)
            repeat(4) { System.arraycopy(a, 0, b, 0, n) } // hangatkan page fault
            var bytes = 0L
            val t0 = System.nanoTime()
            while (System.nanoTime() - t0 < 1_500_000_000L) {
                System.arraycopy(a, 0, b, 0, n)
                System.arraycopy(b, 0, a, 0, n)
                bytes += 2L * n
            }
            val secs = (System.nanoTime() - t0) / 1e9
            log("  buffer=2x${n / (1024 * 1024)}MB  dipindah=${bytes / (1024 * 1024)}MB  t=${f(secs)}s")
            log("  CPU memcpy = ${f(bytes / secs / 1e9)} GB/s")
            log("  catatan: ini CPU<->DRAM, bukan GPU; angka spesifikasi pabrik 25.6 atau 51.2 GB/s")
        } catch (e: OutOfMemoryError) {
            log("  gagal alokasi buffer: $e")
        }
    }

    // ---------------------------------------------------------------- butir 5

    /**
     * Apakah HAL menerima SENSOR_EXPOSURE_TIME di luar 0,1 s yang diiklankan?
     * EXIF tidak dipercaya — aplikasi yang menulisnya bisa saja berbohong.
     * Dicatat dua hal yang independen: nilai yang dilaporkan HAL di
     * TotalCaptureResult, dan kecerahan nyata frame (rata-rata plane Y,
     * dihitung di memori; tidak ada byte gambar yang ditulis).
     */
    private fun testExposureAcceptance(done: () -> Unit) {
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        val id = if (cm.cameraIdList.contains("0")) "0" else cm.cameraIdList.firstOrNull()
        if (id == null) {
            log("== 5. Penerimaan SENSOR_EXPOSURE_TIME: tidak ada kamera ==")
            done(); return
        }
        val ch = cm.getCameraCharacteristics(id)
        val expRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val frameRange = ch.get(CameraCharacteristics.SENSOR_INFO_FRAME_DURATION_RANGE)
        val sensRange = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val size = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.YUV_420_888)
            ?.minByOrNull { it.width.toLong() * it.height }

        log("")
        log("== 5. Penerimaan SENSOR_EXPOSURE_TIME: kamera $id ==")
        log("  diiklankan eksposur=${expRange?.lower}-${expRange?.upper}ns" +
                "  frame=${frameRange?.lower}-${frameRange?.upper}ns" +
                "  sensitivitas=${sensRange?.lower}-${sensRange?.upper}")
        if (expRange == null || frameRange == null || size == null) {
            log("  data tidak lengkap — tes dilewati")
            done(); return
        }

        // 0,1 s = batas yang diiklankan, baseline jalur yang pasti diterima;
        // 0,5 s = angka yang dipakai hack Samsung di Open Camera; 1 s dan
        // 10 s = batas key vendor Samsung sekaligus batas Pro mode bawaan.
        val nilai = listOf(100_000_000L, 500_000_000L, 1_000_000_000L, 10_000_000_000L)

        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 4)
        var luma: Double? = null
        var lumaAt = 0L
        // Semua callback berjalan di satu thread `handler`, jadi luma tidak
        // perlu volatil; lumaAt menolak sisa frame tembakan sebelumnya.
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireNextImage()
            if (img != null) {
                try {
                    luma = meanY(img)
                    lumaAt = System.nanoTime()
                } finally {
                    img.close()
                }
            }
        }, handler)

        var finished = false
        var session: CameraCaptureSession? = null
        var device: CameraDevice? = null
        var watchdog: Runnable? = null

        fun selesai(msg: String) {
            if (finished) return
            finished = true
            watchdog?.let { handler.removeCallbacks(it) }
            if (msg.isNotEmpty()) log("  berhenti: $msg")
            try { session?.close() } catch (e: Exception) { Log.w(TAG, "session.close", e) }
            try { device?.close() } catch (e: Exception) { Log.w(TAG, "device.close", e) }
            try { reader.close() } catch (e: Exception) { Log.w(TAG, "reader.close", e) }
            done()
        }

        fun tembak(i: Int) {
            val want = nilai[i]
            luma = null
            lumaAt = 0L
            val shotStart = System.nanoTime()
            var settled = false

            fun lanjut() {
                if (settled || finished) return
                settled = true
                watchdog?.let { handler.removeCallbacks(it) }
                if (i + 1 >= nilai.size) selesai("") else tembak(i + 1)
            }

            // Eksposur 10 s + 8 s toleransi: tanpa batas waktu, HAL yang
            // diam-menolak membuat langkah ini menggantung selamanya.
            val batasMs = want / 1_000_000L + 8_000L
            val w = Runnable {
                if (!settled && !finished) {
                    log("  minta=${want}ns  tidak ada callback dalam ${batasMs}ms")
                    lanjut()
                }
            }
            watchdog = w
            handler.postDelayed(w, batasMs)

            try {
                // createCaptureRequest melempar CameraAccessException; kalau
                // dibiarkan di luar try, exception-nya keluar dari onConfigured
                // dan menjatuhkan seluruh run, bukan cuma satu nilai.
                val b = device!!.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                b.addTarget(reader.surface)
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                sensRange?.let { b.set(CaptureRequest.SENSOR_SENSITIVITY, it.lower) }
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, want)
                // Frame duration harus >= eksposur. Dibiarkan, template masih
                // membawa default pendek dan HAL memotong eksposur ke situ —
                // request 10 s diterima, lalu diam-diameter jadi ±33 ms.
                if (want > frameRange.upper) {
                    log("  peringatan: frame duration max ${frameRange.upper}ns < minta ${want}ns")
                }
                b.set(
                    CaptureRequest.SENSOR_FRAME_DURATION,
                    want.coerceIn(frameRange.lower, frameRange.upper)
                )

                session!!.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        s: CameraCaptureSession, req: CaptureRequest, result: TotalCaptureResult
                    ) {
                        if (settled || finished) return
                        val reported = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                        val fdReported = result.get(CaptureResult.SENSOR_FRAME_DURATION)
                        val t0 = System.nanoTime()
                        fun coba() {
                            if (settled || finished) return
                            val l = if (luma != null && lumaAt >= shotStart) luma else null
                            if (l == null && System.nanoTime() - t0 < 3_000_000_000L) {
                                handler.postDelayed({ coba() }, 200)
                                return
                            }
                            val lumaStr = if (l == null) "tidak ada" else f(l)
                            val repStr = reported?.toString() ?: "-"
                            val fdStr = fdReported?.let { "${it}ns" } ?: "-"
                            log("  minta=${want}ns  dilapor=${repStr}ns  frame=$fdStr  luma=$lumaStr")
                            lanjut()
                        }
                        coba()
                    }

                    override fun onCaptureFailed(
                        s: CameraCaptureSession, req: CaptureRequest, failure: CaptureFailure
                    ) {
                        if (settled || finished) return
                        log("  minta=${want}ns  DITOLAK HAL reason=${failure.reason}")
                        lanjut()
                    }
                }, handler)
            } catch (e: Exception) {
                log("  minta=${want}ns  capture lempar: $e")
                lanjut()
            }
        }

        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    try {
                        camera.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                session = s
                                tembak(0)
                            }

                            override fun onConfigureFailed(s: CameraCaptureSession) {
                                log("  configure sesi eksposur GAGAL")
                                selesai("sesi gagal")
                            }
                        }, handler)
                    } catch (t: Throwable) {
                        log("  createCaptureSession eksposur gagal: $t")
                        selesai("sesi gagal dibuat")
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    selesai("kamera terputus")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    selesai("openCamera error=$error")
                }
            }, handler)
        } catch (e: Exception) {
            log("  openCamera eksposur lempar: $e")
            selesai("exception")
        }
    }

    /** Rata-rata plane Y disampel tiap piksel ke-8 — cukup untuk membandingkan kecerahan. */
    private fun meanY(img: Image): Double {
        val p = img.planes[0]
        val buf = p.buffer
        val rs = p.rowStride
        val ps = p.pixelStride
        var sum = 0L
        var n = 0L
        var y = 0
        while (y < img.height) {
            val row = y * rs
            var x = 0
            while (x < img.width) {
                sum += buf.get(row + x * ps).toInt() and 0xFF
                n++
                x += 8
            }
            y += 8
        }
        return if (n > 0) sum.toDouble() / n else -1.0
    }

    // --------------------------------------------------------------- utilitas

    private fun thermalStatus(pm: PowerManager): Int =
        if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else -1

    private fun f(v: Double): String = String.format(Locale.US, "%.1f", v)

    private fun constMap(clazz: Class<*>, prefix: String): Map<Int, String> =
        clazz.declaredFields
            .filter { it.type == Int::class.javaPrimitiveType && it.name.startsWith(prefix) }
            .mapNotNull { fld -> try { fld.getInt(null) to fld.name } catch (e: Exception) { null } }
            .toMap()

    private fun log(line: String) {
        sb.append(line).append('\n')
        Log.i(TAG, line)
        render()
    }

    private fun finishUp() {
        if (persisted) return
        persisted = true
        val saved = save(sb.toString())
        Log.i(TAG, "SAVED $saved")
        render("\n---\ntersimpan: $saved")
    }

    /** Gambar ulang lalu selipkan ke baris terakhir, seperti terminal. */
    private fun render(extra: String = "") {
        runOnUiThread {
            tv.text = sb.toString() + extra
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    /**
     * Menyimpan apa adanya kalau pengguna menutup aplikasi sebelum tes selesai —
     * tanpa ini, menutup di tengah jalan berarti kehilangan seluruh hasil.
     *
     * `started` menahan simpanan saat dialog izin: PermissionController tampil
     * sebagai aktivitas di atas, sehingga onStop terpicu sebelum runAll().
     * Tanpa penjaga itu, file kosong tersimpan lebih dulu dan hasil aslinya
     * tidak pernah ikut tertulis.
     */
    override fun onStop() {
        super.onStop()
        if (!started || persisted) return
        log("  CATATAN: aplikasi masuk latar belakang — Android akan mematikan kameranya")
        finishUp()
    }

    private fun save(text: String): String {
        if (Build.VERSION.SDK_INT < 29) return "butuh API 29+ untuk MediaStore.Downloads"
        return try {
            val name = "rawprobe-" + SimpleDateFormat("MMdd-HHmmss", Locale.US).format(Date()) + ".txt"
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                ?: return "gagal insert MediaStore"
            contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            cv.clear()
            cv.put(MediaStore.Downloads.IS_PENDING, 0)
            contentResolver.update(uri, cv, null, null)
            "/sdcard/Download/$name"
        } catch (e: Exception) {
            "gagal simpan: $e"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        thread?.quitSafely()
    }
}
