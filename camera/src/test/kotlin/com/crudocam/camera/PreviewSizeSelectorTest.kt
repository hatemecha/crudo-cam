package com.crudocam.camera

import com.crudocam.core.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewSizeSelectorTest {
    @Test
    fun `prefers a bounded size with the view aspect ratio`() {
        val result = PreviewSizeSelector.select(
            candidates = listOf(
                IntSize(4000, 3000),
                IntSize(1920, 1080),
                IntSize(1280, 720),
                IntSize(1440, 1080),
            ),
            viewSize = IntSize(1080, 1920),
        )

        assertEquals(IntSize(1920, 1080), result)
    }

    @Test
    fun `falls back to the smallest candidate when all exceed the texture bound`() {
        val result = PreviewSizeSelector.select(
            candidates = listOf(IntSize(3840, 2160), IntSize(2560, 1440)),
            viewSize = IntSize(1920, 1080),
        )

        assertEquals(IntSize(2560, 1440), result)
    }
}
