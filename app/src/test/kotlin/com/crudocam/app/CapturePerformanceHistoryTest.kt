package com.crudocam.app

import com.crudocam.core.LensFacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CapturePerformanceHistoryTest {
    @Test
    fun `reports bounded p50 p90 and max by format facing and resolution`() {
        val history = CapturePerformanceHistory(maximumSamples = 3)
        listOf(10.0, 20.0, 30.0, 40.0).forEach { duration ->
            history.record(
                CapturePerformanceSample("RAW", LensFacing.FRONT, 4000, 3000, duration),
            )
        }

        val line = history.summaryLines().single()

        assertTrue(line.contains("RAW/FRONT/4000x3000"))
        assertTrue(line.contains("n=3"))
        assertTrue(line.contains("p50=30.0ms"))
        assertTrue(line.contains("p90=40.0ms"))
        assertTrue(line.contains("max=40.0ms"))
        assertEquals(1, history.summaryLines().size)
    }
}
