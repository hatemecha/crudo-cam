package com.crudocam.camera

import com.crudocam.core.IntRect
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureFramingTest {
    @Test
    fun `keeps a full four three sensor unchanged`() {
        assertEquals(
            IntRect(0, 0, 4000, 3000),
            CaptureFraming.centerCrop(IntRect(0, 0, 4000, 3000)),
        )
    }

    @Test
    fun `creates an explicit centered aligned crop from a wide stream`() {
        assertEquals(
            IntRect(600, 20, 4600, 3020),
            CaptureFraming.centerCrop(IntRect(100, 20, 5100, 3020)),
        )
    }

    @Test
    fun `preserves nonzero offsets when cropping a tall sensor region`() {
        assertEquals(
            IntRect(10, 632, 3010, 2882),
            CaptureFraming.centerCrop(IntRect(10, 8, 3010, 3508)),
        )
    }
}
