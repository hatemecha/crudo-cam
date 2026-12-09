package com.crudocam.app

import com.crudocam.app.settings.GalleryOrder
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryViewerPolicyTest {
    @Test
    fun `a twelve megapixel photo is decoded without downsampling for the viewer`() {
        assertEquals(1, imageDecodeSampleSize(width = 4000, height = 3000, maximumSide = 4096))
    }

    @Test
    fun `very large photos use a power of two sample`() {
        assertEquals(2, imageDecodeSampleSize(width = 8000, height = 6000, maximumSide = 4096))
    }

    @Test
    fun `deleting keeps the same slot unless the last photo was removed`() {
        assertEquals(1, viewerIndexAfterDeletion(deletedIndex = 1, remainingCount = 2))
        assertEquals(1, viewerIndexAfterDeletion(deletedIndex = 2, remainingCount = 2))
        assertEquals(0, viewerIndexAfterDeletion(deletedIndex = 0, remainingCount = 0))
    }

    @Test
    fun `gallery and viewer use the same selected order`() {
        val newestFirst = listOf(3L, 2L, 1L)

        assertEquals(
            listOf(1L, 2L, 3L),
            applyGalleryOrder(newestFirst, GalleryOrder.OLDEST_FIRST),
        )
        assertEquals(
            newestFirst,
            applyGalleryOrder(newestFirst, GalleryOrder.NEWEST_FIRST),
        )
    }

    @Test
    fun `opening a stream succeeds even when the decoder itself returns no bitmap for bounds`() {
        var decoderWasCalled = false

        useRequiredStream(
            stream = ByteArrayInputStream(byteArrayOf(1, 2, 3)),
            unavailableMessage = "No se pudo abrir el JPEG",
        ) {
            decoderWasCalled = true
            null // BitmapFactory does this intentionally with inJustDecodeBounds.
        }

        assertEquals(true, decoderWasCalled)
    }
}
