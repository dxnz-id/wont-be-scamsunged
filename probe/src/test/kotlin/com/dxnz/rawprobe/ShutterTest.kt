package com.dxnz.rawprobe

import org.junit.Assert.assertEquals
import org.junit.Test

class ShutterTest {
    @Test
    fun humanizesExposureNanos() {
        assertEquals("1/10 dtk", shutterStr(100_000_000L))
        assertEquals("10.0 dtk", shutterStr(10_000_000_000L))
        assertEquals("1/33333 dtk", shutterStr(30_000L))
        assertEquals("-", shutterStr(null))
        assertEquals("-", shutterStr(0L))
    }
}
