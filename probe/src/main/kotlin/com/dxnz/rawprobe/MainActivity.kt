package com.dxnz.rawprobe

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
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
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "RawProbe"
        private const val RC_CAMERA = 1

        private const val DETIK_PER_KAMERA = 20L

        private const val HANYA_EKSPOSUR = true

        private val STAGE_TITLE = mapOf(
            "codecs" to "Daftar codec",
            "cameraQuery" to "Karakteristik kamera",
            "bandwidth" to "Bandwidth RAM"
        )
    }

    private val sb = StringBuilder()
    private lateinit var handler: Handler
    private var thread: HandlerThread? = null
    private var persisted = false
    private var started = false
    private val logText = mutableStateOf("")
    private val extraText = mutableStateOf("")
    private var stageStart = 0
    private val stageIndex = mutableStateOf(0)
    private val stageTotal = mutableStateOf(0)
    private val stageTitle = mutableStateOf("")
    private val thumbnail = mutableStateOf<Bitmap?>(null)
    private val camInfo = mutableStateOf(listOf<Pair<String, String>>())
    private val stageResults = mutableStateOf(listOf<Pair<String, String>>())
    private val finalVerdict = mutableStateOf("")
    private val finished = mutableStateOf(false)
    private var normalEnd = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread = HandlerThread("probe").also { it.start() }
        handler = Handler(thread!!.looper)

        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            val scheme = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
                Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = scheme) {
                ProbeScreen()
            }
        }

        startProbe()
    }

    private fun startProbe() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            runAll(true)
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), RC_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != RC_CAMERA) return
        runAll(grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
    }

    private fun restart() {
        handler.removeCallbacksAndMessages(null)
        sb.setLength(0)
        stageStart = 0
        stageIndex.value = 0
        stageTotal.value = 0
        stageTitle.value = ""
        stageResults.value = emptyList()
        finalVerdict.value = ""
        thumbnail.value = null
        finished.value = false
        normalEnd = false
        persisted = false
        log("=== ULANGI ===")
        startProbe()
    }

    private fun runAll(hasCameraPermission: Boolean) {
        started = true
        log("=== RAW PROBE ===")
        log("device=${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT}")
        log("camera permission=$hasCameraPermission")

        val rawIds = if (hasCameraPermission && !HANYA_EKSPOSUR) rawCameras() else emptyList()
        stageTotal.value = if (HANYA_EKSPOSUR) 1 else if (hasCameraPermission) 4 + rawIds.size else 3

        if (!HANYA_EKSPOSUR) {
            step("codecs") { testCodecs() }
            step("cameraQuery") { testCameraQuery() }
        }

        if (hasCameraPermission) {

            if (rawIds.isEmpty() && !HANYA_EKSPOSUR) log("tidak ada kamera yang mengekspos RAW_SENSOR")

            fun jalankan(i: Int) {
                if (i >= rawIds.size) {

                    fun akhir() {
                        normalEnd = true
                        if (!HANYA_EKSPOSUR) step("bandwidth") { testBandwidth() }
                        finishUp()
                        finished.value = true
                    }
                    beginStage("Penerimaan waktu eksposur")
                    try {
                        testExposureAcceptance { akhir() }
                    } catch (t: Throwable) {
                        log("  GAGAL exposure: $t")
                        akhir()
                    }
                    return
                }
                beginStage("Uji ketahanan RAW · kamera ${rawIds[i]}")
                try {
                    testRawSustained(rawIds[i], DETIK_PER_KAMERA) {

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
            normalEnd = true
            if (!HANYA_EKSPOSUR) step("bandwidth") { testBandwidth() }
            finishUp()
            finished.value = true
        }
    }

    private fun beginStage(title: String) {
        if (stageIndex.value > 0)
            stageResults.value = stageResults.value +
                (stageTitle.value to verdictOf(sb.substring(stageStart)))
        stageStart = sb.length
        stageTitle.value = title
        stageIndex.value = stageIndex.value + 1
        thumbnail.value = null
        camInfo.value = emptyList()
    }

    private fun step(label: String, body: () -> Unit) {
        beginStage(STAGE_TITLE[label] ?: label)
        try {
            body()
        } catch (t: Throwable) {
            log("  GAGAL $label: $t")
        }
    }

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

    private fun testCameraQuery() {
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        log("")
        log("== 1. CameraCharacteristics + StreamConfigurationMap ==")
        for (id in cm.cameraIdList) {
            val ch = cm.getCameraCharacteristics(id)
            log("  camera $id hwLevel=${ch.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)}" +
                    " facing=${ch.get(CameraCharacteristics.LENS_FACING)}")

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

        val expRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)

        log("")
        log("== 2. RAW ${seconds}s: kamera=$id ${size.width}x${size.height} ==")
        log("  AE fps range tersedia=${fpsRanges?.joinToString { "${it.lower}-${it.upper}" }}")

        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.RAW_SENSOR, 4)
        var consumed = 0
        var starved = 0
        var thumbTried = false
        reader.setOnImageAvailableListener({ r ->
            var img: Image? = null
            try {
                img = r.acquireNextImage()
                if (img != null) {
                    consumed++
                    if (!thumbTried) {
                        thumbTried = true
                        val bmp = thumbOf(img)
                        runOnUiThread { thumbnail.value = bmp }
                    }
                } else {
                    starved++
                }
            } catch (e: Exception) {
            } finally {
                img?.close()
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
                if (halFrames == 0) setCamInfo(camFields(result))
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

    private fun testBandwidth() {
        log("")
        log("== 4. Bandwidth RAM (CPU memcpy) ==")
        try {

            val n = 32 * 1024 * 1024
            val a = ByteArray(n)
            val b = ByteArray(n)
            repeat(4) { System.arraycopy(a, 0, b, 0, n) }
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

    private fun testExposureAcceptance(done: () -> Unit) {
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        val id = if (cm.cameraIdList.contains("0")) "0" else cm.cameraIdList.firstOrNull()
        if (id == null) {
            log("== 5. Penerimaan SENSOR_EXPOSURE_TIME: tidak ada kamera ==")
            done(); return
        }
        val ch = cm.getCameraCharacteristics(id)
        val expRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val maxFdRaw = ch.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION)
        val sensRange = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val streamMap = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val size = streamMap
            ?.getOutputSizes(ImageFormat.YUV_420_888)
            ?.minByOrNull { it.width.toLong() * it.height }

        val minFd = size?.let { streamMap?.getOutputMinFrameDuration(ImageFormat.YUV_420_888, it) }
            ?: 0L

        log("")
        log("== 5. Penerimaan SENSOR_EXPOSURE_TIME: kamera $id ==")
        log("  diiklankan eksposur=${expRange?.lower}-${expRange?.upper}ns" +
                "  frameDurasi=$minFd-${maxFdRaw}ns" +
                "  sensitivitas=${sensRange?.lower}-${sensRange?.upper}")
        if (expRange == null || maxFdRaw == null || size == null) {
            log("  data tidak lengkap — tes dilewati")
            done(); return
        }

        val nilai = listOf(100_000_000L, 500_000_000L, 1_000_000_000L, 10_000_000_000L)

        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 4)
        var luma: Double? = null
        var lumaAt = 0L
        var thumbTried = false

        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireNextImage()
            if (img != null) {
                try {
                    luma = meanY(img)
                    lumaAt = System.nanoTime()
                    if (!thumbTried) {
                        thumbTried = true
                        val bmp = thumbOf(img)
                        runOnUiThread { thumbnail.value = bmp }
                    }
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

                val b = device!!.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                b.addTarget(reader.surface)
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                sensRange?.let { b.set(CaptureRequest.SENSOR_SENSITIVITY, it.lower) }
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, want)

                b.set(CaptureRequest.SENSOR_FRAME_DURATION, want)
                b.set(CaptureRequest.Key("samsung.android.control.shootingMode", Integer.TYPE), 5)

                session!!.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        s: CameraCaptureSession, req: CaptureRequest, result: TotalCaptureResult
                    ) {
                        if (settled || finished) return
                        setCamInfo(camFields(result))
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
                            val isoNow = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: "-"
                            val aeNow = result.get(CaptureResult.CONTROL_AE_STATE)
                            val aeStr = aeNow?.let { constMap(CameraMetadata::class.java, "CONTROL_AE_STATE_")[it] ?: "$it" } ?: "-"
                            log("  minta=${want}ns  dilapor=${repStr}ns  frame=$fdStr  luma=$lumaStr  iso=$isoNow  ae=$aeStr")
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
                    runCatching {
                        val cls = camera.javaClass
                        val semua = (cls.methods.toList() + cls.declaredMethods.toList())
                            .distinctBy { it.name + it.parameterTypes.joinToString(",") { p -> p.name } }
                        semua.filter { it.name.contains("aram", true) || it.name.contains("raw", true) }
                            .forEach {
                                log("  kandidat ${cls.simpleName}.${it.name}(${it.parameterTypes.joinToString(",") { p -> p.simpleName }})")
                            }
                        val m = semua.firstOrNull {
                            it.name == "setParameters" && it.parameterTypes.contentEquals(arrayOf<Class<*>>(String::class.java))
                        } ?: semua.firstOrNull {
                            it.name == "setCameraParameter" && it.parameterTypes.contentEquals(arrayOf<Class<*>>(String::class.java))
                        } ?: semua.firstOrNull {
                            it.name.contains("aram", true) && it.parameterTypes.contentEquals(arrayOf<Class<*>>(String::class.java))
                        }
                        if (m != null) {
                            m.isAccessible = true
                            m.invoke(camera, "first-entrance=false;samsungcamera=true;factorytest=false;shootingmode=5;recording-fps=0;sw-vdis=false;video-beautyface=false;vtmode=0;operation_mode=none;ssm_shot_mode=0;recording_dr_mode=sdr;sw-super_vdis=false;stream_type=0;")
                            log("  setParameter terpanggil: ${m.name}")
                        } else {
                            log("  tidak ada method setParameter(String) di ${cls.simpleName}")
                        }
                    }.onFailure { log("  setParameter gagal: ${it.javaClass.simpleName}: ${it.message}") }
                    try {
                        val sessCb = object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                session = s
                                tembak(0)
                            }

                            override fun onConfigureFailed(s: CameraCaptureSession) {
                                log("  configure sesi eksposur GAGAL")
                                selesai("sesi gagal")
                            }
                        }
                        if (Build.VERSION.SDK_INT >= 28) {
                            val sc = SessionConfiguration(
                                SessionConfiguration.SESSION_REGULAR,
                                listOf(OutputConfiguration(reader.surface)),
                                { r -> handler.post(r) },
                                sessCb
                            )
                            val pb = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                            pb.set(CaptureRequest.Key("samsung.android.control.shootingMode", Integer.TYPE), 5)
                            sc.sessionParameters = pb.build()
                            camera.createCaptureSession(sc)
                            log("  sesi eksposur: shootingMode=5 dikirim sebagai session parameter")
                        } else {
                            camera.createCaptureSession(listOf(reader.surface), sessCb, handler)
                        }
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

    private fun thermalStatus(pm: PowerManager): Int =
        if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else -1

    private fun f(v: Double): String = String.format(Locale.US, "%.1f", v)

    private fun constMap(clazz: Class<*>, prefix: String): Map<Int, String> =
        clazz.declaredFields
            .filter { it.type == Int::class.javaPrimitiveType && it.name.startsWith(prefix) }
            .mapNotNull { fld -> try { fld.getInt(null) to fld.name } catch (e: Exception) { null } }
            .toMap()

    private fun setCamInfo(v: List<Pair<String, String>>) {
        if (v != camInfo.value) camInfo.value = v
    }

    private fun camFields(result: TotalCaptureResult): List<Pair<String, String>> {
        val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
        val ns = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        val gains = result.get(CaptureResult.COLOR_CORRECTION_GAINS)
        val awb = result.get(CaptureResult.CONTROL_AWB_STATE)
        val fd = result.get(CaptureResult.SENSOR_FRAME_DURATION)
        val ae = result.get(CaptureResult.CONTROL_AE_STATE)
        val focus = result.get(CaptureResult.LENS_FOCUS_DISTANCE)
        val gainsStr = gains?.let {
            String.format(Locale.US, "%.1f/%.1f/%.1f/%.1f", it.red, it.greenEven, it.greenOdd, it.blue)
        }
        val awbNames = constMap(CameraMetadata::class.java, "CONTROL_AWB_STATE_")
        val aeNames = constMap(CameraMetadata::class.java, "CONTROL_AE_STATE_")
        return listOf(
            "ISO" to (iso?.toString() ?: "-"),
            "Shutter" to (if (ns == null) "-" else "${ns}ns · ${shutterStr(ns)}"),
            "WB" to (if (gainsStr == null) "-" else "R$gainsStr · " +
                    (awb?.let { awbNames[it]?.removePrefix("CONTROL_AWB_STATE_") ?: it.toString() } ?: "-")),
            "Frame" to (if (fd == null) "-" else "${fd}ns · ${f(1e9 / fd)} fps"),
            "AE" to (ae?.let { aeNames[it]?.removePrefix("CONTROL_AE_STATE_") ?: it.toString() } ?: "-"),
            "Fokus" to (focus?.let { "$it m" } ?: "-")
        )
    }

    private fun log(line: String) {
        sb.append(line).append('\n')
        Log.i(TAG, line)
        render()
    }

    private fun finishUp() {
        if (persisted) return
        persisted = true
        if (normalEnd) {
            if (stageIndex.value > 0)
                stageResults.value = stageResults.value +
                    (stageTitle.value to verdictOf(sb.substring(stageStart)))
            finalVerdict.value = verdictOf(sb.toString())
        }
        val saved = save(sb.toString())
        Log.i(TAG, "SAVED $saved")
        render("\n---\ntersimpan: $saved")
    }

    private fun render(extra: String = "") {
        runOnUiThread {
            logText.value = sb.substring(stageStart)
            extraText.value = extra
        }
    }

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

    @Composable
    private fun ProbeScreen() {
        val state = rememberScrollState()
        val tick = remember { mutableStateOf(0) }
        LaunchedEffect(Unit) {
            snapshotFlow { state.maxValue }.collect { state.scrollTo(it) }
        }
        LaunchedEffect(finished.value) {
            if (!finished.value) {
                tick.value = 0
                while (true) {
                    delay(1000)
                    tick.value++
                }
            }
        }
        val mmss = String.format(Locale.US, "%02d:%02d", tick.value / 60, tick.value % 60)
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "TAHAP ${stageIndex.value} DARI ${stageTotal.value}",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stageTitle.value,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = mmss,
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(Modifier.height(8.dp))
                StageMap()
            }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(state)
                    .padding(horizontal = 16.dp)
            ) {
                if (thumbnail.value != null) {
                    Image(
                        bitmap = thumbnail.value!!.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(4f/3f)
                            .clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(Modifier.height(12.dp))
                }
                if (camInfo.value.isNotEmpty()) {
                    SettingsCard(camInfo.value)
                    Spacer(Modifier.height(12.dp))
                }
                if (finished.value && normalEnd) {
                    Summary()
                } else {
                    Text(
                        text = logText.value + extraText.value,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }

    @Composable
    private fun StageMap() {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (i in 1..stageTotal.value) {
                val done = finished.value || i < stageIndex.value
                val current = !finished.value && i == stageIndex.value
                val bg = when {
                    done -> MaterialTheme.colorScheme.primary
                    current -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant
                }
                val fg = when {
                    done -> MaterialTheme.colorScheme.onPrimary
                    current -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(bg),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (done) "✓" else "$i",
                        style = MaterialTheme.typography.labelSmall,
                        color = fg
                    )
                }
            }
        }
    }

    @Composable
    private fun SettingsCard(items: List<Pair<String, String>>) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            )
        ) {
            Column(
                Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (row in items.chunked(3)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for ((label, value) in row) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Summary() {
        val verdict = finalVerdict.value
        val results = stageResults.value
        val lulus = results.count { !it.second.startsWith("ULANGI") }
        val banner = when {
            verdict.startsWith("ULANGI") -> MaterialTheme.colorScheme.errorContainer
            verdict == "SELESAI, ada catatan" -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.primaryContainer
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = banner)
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(
                    text = verdict,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$lulus dari ${results.size} tahap lulus",
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        for ((title, v) in results) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (v.startsWith("ULANGI")) "✗" else "✓",
                    color = if (v.startsWith("ULANGI"))
                        MaterialTheme.colorScheme.error
                    else
                        MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(text = "$title — $v")
            }
        }
        Text(
            text = extraText.value,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(16.dp))
        FilledTonalButton(onClick = { restart() }, modifier = Modifier.fillMaxWidth()) {
            Text("Ulangi")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        thread?.quitSafely()
    }
}

private fun thumbOf(img: Image): Bitmap {
    val step = maxOf(1, img.width / 320)
    val bw = img.width / step
    val bh = img.height / step
    val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
    val p = img.planes[0]
    val buf = p.buffer
    val rs = p.rowStride
    val ps = p.pixelStride
    val cap = buf.capacity()
    for (y in 0 until bh) {
        val row = y * step * rs
        for (x in 0 until bw) {
            val idx = row + x * step * ps
            if (idx >= cap) break
            val v = buf.get(idx).toInt() and 0xFF
            bmp.setPixel(x, y, Color.rgb(v, v, v))
        }
    }
    return bmp
}

private val LUMA_LINE = Regex("minta=(\\d+)ns\\s+dilapor=(-?\\d+)ns.*luma=([0-9.]+)")
private val THERMAL_LINE = Regex("thermal\\s*: sebelum=(-?\\d+) sesudah=(-?\\d+)")
private val STARVED_LINE = Regex("starved=(\\d+)")
private val FAILED_LINE = Regex("onCaptureFailed=(\\d+)")

fun shutterStr(ns: Long?): String {
    if (ns == null || ns <= 0L) return "-"
    return if (ns >= 1_000_000_000L)
        String.format(Locale.US, "%.1f", ns / 1e9) + " dtk"
    else "1/" + Math.round(1e9 / ns) + " dtk"
}

fun verdictOf(log: String): String {
    val lines = log.lines()

    val fatal = lines.any { raw ->
        val l = raw.lowercase()
        when {
            "oncapturefailed=" in l -> false
            "berhenti:" in l -> "berhenti: batas waktu" !in l
            "gagal" in l -> true
            "ditolak hal" in l -> true
            "error=" in l -> true
            "tidak ada callback" in l -> true
            "lempar" in l -> true
            "butuh api 29+" in l -> true
            "dilewati" in l -> true
            else -> false
        }
    }
    if (fatal) return "ULANGI"

    val lumaLines = lines.filter { "luma=" in it }
    if (lumaLines.isNotEmpty()) {
        if (lumaLines.any { "luma=tidak ada" in it }) return "ULANGI — adegan gelap"
        val rows = lumaLines.mapNotNull { LUMA_LINE.find(it)?.groupValues }
        if (rows.size == lumaLines.size) {
            if (rows.any { it[1] != it[2] }) return "ULANGI"
            val nums = rows.mapNotNull { it[3].toDoubleOrNull() }
            if (nums.size >= 4 && nums.all { it < 5.0 }) {
                val lo = nums.minOrNull()!!
                val hi = nums.maxOrNull()!!
                if (hi - lo <= 1.0) return "ULANGI — adegan gelap"
            }
            val pairs = rows.mapNotNull { r ->
                val minta = r[1].toLongOrNull()
                val luma = r[3].toDoubleOrNull()
                if (minta != null && luma != null) minta to luma else null
            }
            if (pairs.size >= 2) {
                val minShot = pairs.minBy { it.first }
                val maxShot = pairs.maxBy { it.first }
                if (maxShot.second < 250.0 && maxShot.second < minShot.second * 10.0)
                    return "ULANGI — eksposur tidak diterapkan"
            }
        }
    }

    val thermalUp = lines.any { raw ->
        val m = THERMAL_LINE.find(raw)?.groupValues ?: return@any false
        val a = m[1].toIntOrNull() ?: return@any false
        val b = m[2].toIntOrNull() ?: return@any false
        a >= 0 && b > a
    }
    val starved = STARVED_LINE.find(log)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val failed = FAILED_LINE.find(log)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    if (thermalUp || starved > 0 || failed > 0) return "SELESAI, ada catatan"
    return "SELESAI"
}
