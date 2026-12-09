package com.crudocam.camera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreeAFrameGateTest {
    @Test
    fun `rejects stale converged frames from before the trigger cycle`() {
        val boundary = ThreeACycleBoundary(frameNumber = 80, sensorTimestampNs = 8_000)

        assertFalse(ThreeAFrameGate.isAfterBoundary(80, 8_000, boundary))
        assertFalse(ThreeAFrameGate.isAfterBoundary(81, 7_999, boundary))
        assertTrue(ThreeAFrameGate.isAfterBoundary(81, 8_001, boundary))
    }
}
