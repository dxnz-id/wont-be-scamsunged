package com.dxnz.rawprobe

import org.junit.Assert.assertEquals
import org.junit.Test

class VerdictTest {

    private val cleanRun = """
        == 2. RAW 20s: kamera=0 4128x3096 ==
          AE fps range tersedia=15-30
          repeating jalan, mode=shutter tetap 166667ns (AE mati), durasi 20s (tanpa tulis disk)
          berhenti: batas waktu
          elapsed=20.0s
          HAL selesai   : 400 frame  = 20.0 fps
          ImageReader   : 400 frame  = 20.0 fps  (starved=0)
          gagal         : onCaptureFailed=0  onCaptureBufferLost=0
          thermal       : sebelum=0 sesudah=0
          minta=100000000ns  dilapor=100000000ns  frame=100000000ns  luma=20.0
          minta=500000000ns  dilapor=500000000ns  frame=500000000ns  luma=50.0
          minta=1000000000ns  dilapor=1000000000ns  frame=1000000000ns  luma=100.0
          minta=10000000000ns  dilapor=10000000000ns  frame=10000000000ns  luma=200.0
    """.trimIndent()

    private val thermalRise = cleanRun + "\n  thermal       : sebelum=0 sesudah=2\n"
    private val starvedRun = cleanRun.replace("(starved=0)", "(starved=3)")
    private val sessionFail = cleanRun + "\n  configure sesi eksposur GAGAL\n"
    private val cameraLost = cleanRun.replace("berhenti: batas waktu", "berhenti: kamera terputus")
    private val lemparFail = cleanRun +
        "\n  minta=100000000ns  capture lempar: java.lang.IllegalStateException\n"
    private val skipped = cleanRun + "\n  RAW test dilewati: izin CAMERA tidak diberikan\n"

    private val clamped = """
        minta=10000000000ns  dilapor=100000000ns  frame=100000000ns  luma=2.8
        minta=10000000000ns  dilapor=100000000ns  frame=100000000ns  luma=2.8
        minta=10000000000ns  dilapor=100000000ns  frame=100000000ns  luma=2.8
        minta=10000000000ns  dilapor=100000000ns  frame=100000000ns  luma=2.8
    """.trimIndent()

    private val darkScene = """
        minta=100000000ns  dilapor=100000000ns  frame=100000000ns  luma=2.8
        minta=500000000ns  dilapor=500000000ns  frame=500000000ns  luma=2.8
        minta=1000000000ns  dilapor=1000000000ns  frame=1000000000ns  luma=2.8
        minta=10000000000ns  dilapor=10000000000ns  frame=10000000000ns  luma=2.8
    """.trimIndent()

    private val flatLitRun = """
        minta=100000000ns  dilapor=100000000ns  frame=100000000ns  luma=22.2  iso=25 ae=INACTIVE
        minta=500000000ns  dilapor=500000000ns  frame=500000000ns  luma=20.9  iso=25 ae=INACTIVE
        minta=1000000000ns  dilapor=1000000000ns  frame=1000000000ns  luma=20.6  iso=25 ae=INACTIVE
        minta=10000000000ns  dilapor=10000000000ns  frame=10000000000ns  luma=20.4  iso=25 ae=INACTIVE
    """.trimIndent()

    private val saturatedRun = """
        minta=100000000ns  dilapor=100000000ns  frame=100000000ns  luma=100.0
        minta=500000000ns  dilapor=500000000ns  frame=500000000ns  luma=150.0
        minta=1000000000ns  dilapor=1000000000ns  frame=1000000000ns  luma=200.0
        minta=10000000000ns  dilapor=10000000000ns  frame=10000000000ns  luma=255.0
    """.trimIndent()

    private val noLuma = """
        minta=100000000ns  dilapor=100000000ns  frame=100000000ns  luma=tidak ada
        minta=500000000ns  dilapor=500000000ns  frame=500000000ns  luma=tidak ada
        minta=1000000000ns  dilapor=1000000000ns  frame=1000000000ns  luma=tidak ada
        minta=10000000000ns  dilapor=10000000000ns  frame=10000000000ns  luma=tidak ada
    """.trimIndent()

    @Test
    fun healthyRunReportsSuccess() {
        assertEquals("SELESAI", verdictOf(cleanRun))
    }

    @Test
    fun risingThermalReportsANote() {
        assertEquals("SELESAI, ada catatan", verdictOf(thermalRise))
    }

    @Test
    fun starvedFramesReportANote() {
        assertEquals("SELESAI, ada catatan", verdictOf(starvedRun))
    }

    @Test
    fun failedSessionSaysRetry() {
        assertEquals("ULANGI", verdictOf(sessionFail))
    }

    @Test
    fun disconnectedCameraSaysRetry() {
        assertEquals("ULANGI", verdictOf(cameraLost))
    }

    @Test
    fun thrownCaptureSaysRetry() {
        assertEquals("ULANGI", verdictOf(lemparFail))
    }

    @Test
    fun skippedCameraTestSaysRetry() {
        assertEquals("ULANGI", verdictOf(skipped))
    }

    @Test
    fun halAppliedADifferentExposureSaysRetry() {
        assertEquals("ULANGI", verdictOf(clamped))
    }

    @Test
    fun flatDarkFrameSaysRetryWithTheSceneReason() {
        assertEquals("ULANGI — adegan gelap", verdictOf(darkScene))
    }

    @Test
    fun missingFrameSaysRetryWithTheSceneReason() {
        assertEquals("ULANGI — adegan gelap", verdictOf(noLuma))
    }

    @Test
    fun flatLitSceneSaysExposureNotApplied() {
        assertEquals("ULANGI — eksposur tidak diterapkan", verdictOf(flatLitRun))
    }

    @Test
    fun saturatedRunReportsSuccess() {
        assertEquals("SELESAI", verdictOf(saturatedRun))
    }
}
