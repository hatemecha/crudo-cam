package com.crudocam.pipeline

import com.crudocam.core.IntRect
import com.crudocam.core.IntSize
import com.crudocam.core.RawByteOrder
import com.crudocam.core.RawPlane
import org.junit.Assert.assertEquals
import org.junit.Test

class RawSampleReaderTest {
    @Test
    fun `reads little endian samples while skipping row padding`() {
        val plane = RawPlane(
            bytes = byteArrayOf(
                1, 0, 2, 0, 99, 99,
                3, 0, 4, 0, 88, 88,
            ),
            size = IntSize(2, 2),
            rowStride = 6,
            pixelStride = 2,
            byteOrder = RawByteOrder.LITTLE_ENDIAN,
            timestampNs = 10,
            sha256 = "raw",
        )

        val reader = RawSampleReader(plane)

        assertEquals(1, reader.read(0, 0))
        assertEquals(2, reader.read(1, 0))
        assertEquals(3, reader.read(0, 1))
        assertEquals(4, reader.read(1, 1))
    }

    @Test
    fun `reads big endian samples with a crop and nonstandard pixel stride`() {
        val plane = RawPlane(
            bytes = byteArrayOf(
                0, 1, 55, 55, 0, 2, 55, 55,
                0, 3, 44, 44, 0, 4, 44, 44,
            ),
            size = IntSize(2, 2),
            crop = IntRect(1, 0, 2, 2),
            rowStride = 8,
            pixelStride = 4,
            byteOrder = RawByteOrder.BIG_ENDIAN,
            timestampNs = 10,
            sha256 = "raw",
        )

        val reader = RawSampleReader(plane)

        assertEquals(2, reader.read(0, 0))
        assertEquals(4, reader.read(0, 1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects a buffer that cannot contain the declared final sample`() {
        RawSampleReader(
            RawPlane(
                bytes = byteArrayOf(1, 0),
                size = IntSize(2, 2),
                rowStride = 4,
                pixelStride = 2,
                byteOrder = RawByteOrder.LITTLE_ENDIAN,
                timestampNs = 10,
                sha256 = "raw",
            ),
        )
    }
}

