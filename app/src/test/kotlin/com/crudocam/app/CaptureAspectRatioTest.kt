package com.crudocam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureAspectRatioTest {
    @Test
    fun `production framing is fixed to four three`() {
        assertEquals(4.0 / 3.0, CaptureAspectRatio.FOUR_THREE.sensorRatio!!, 0.0)
        assertEquals(listOf(CaptureAspectRatio.FOUR_THREE), CaptureAspectRatio.entries)
    }
}
