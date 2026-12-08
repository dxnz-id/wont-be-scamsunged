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
import android.hardware.camera2.TotalCaptureResult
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
 * Probe mentah untuk empat pertanyaan: ukuran/laju RAW, daya tahan RAW,
 * format warna encoder, dan bandwidth RAM. Semua hasil dicetak ke logcat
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
                    step("bandwidth") { testBandwidth() }
                    finishUp()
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
            // Nilai dynamicRangeProfiles/colorSpaceProfiles sudah diketahui dari
            // device_camera_info dan dari log hook, jadi tidak perlu dibaca ulang.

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
