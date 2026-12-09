package com.crudocam.camera

import com.crudocam.core.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class YuvCaptureSizeSelectorTest {
    @Test
    fun `prefers preview aspect ratio over a larger square stream`() {
        val ranked = YuvCaptureSizeSelector.rank(
            candidates = listOf(
                selection(2944, 2944),
                selection(3264, 1836),
                selection(2560, 1920),
            ),
            targetAspectRatio = 16.0 / 9.0,
        )

        assertEquals(IntSize(3264, 1836), ranked.first().size)
        assertEquals(IntSize(2944, 2944), ranked.last().size)
    }

    @Test
    fun `prefers the largest stream when aspect ratios tie`() {
        val ranked = YuvCaptureSizeSelector.rank(
            candidates = listOf(selection(1280, 720), selection(3264, 1836)),
            targetAspectRatio = 16.0 / 9.0,
        )

        assertEquals(IntSize(3264, 1836), ranked.first().size)
    }

    @Test
    fun `selects square and four-three streams when explicitly requested`() {
        val candidates = listOf(
            selection(2944, 2944),
            selection(3264, 1836),
            selection(2560, 1920),
        )

        assertEquals(
            IntSize(2944, 2944),
            YuvCaptureSizeSelector.rank(candidates, 1.0).first().size,
        )
        assertEquals(
            IntSize(2560, 1920),
            YuvCaptureSizeSelector.rank(candidates, 4.0 / 3.0).first().size,
        )
    }

    private fun selection(width: Int, height: Int) =
        MemorySafeYuvSelection(IntSize(width, height), estimatedPeakBytes = 1)
}
