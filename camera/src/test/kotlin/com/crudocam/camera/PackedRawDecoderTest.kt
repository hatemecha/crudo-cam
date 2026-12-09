package com.crudocam.camera

import com.crudocam.core.IntSize
import com.crudocam.core.SourceProvenance
import org.junit.Assert.assertEquals
import org.junit.Test

class PackedRawDecoderTest {
    @Test
    fun `unpacks RAW10 bit exactly while ignoring row padding`() {
        val values = intArrayOf(0x001, 0x155, 0x2aa, 0x3ff)
        val packed = pack10(values) + byteArrayOf(99, 99, 99)

        val decoded = PackedRawDecoder.decode(
            packed = packed + packed,
            size = IntSize(4, 2),
            rowStride = 8,
            timestampNs = 1,
            provenance = SourceProvenance.PACKED_RAW10,
        )

        values.forEachIndexed { x, expected ->
            assertEquals(expected, decoded.sample(x, 0))
        }
    }

    @Test
    fun `unpacks RAW12 bit exactly`() {
        val values = intArrayOf(0x001, 0x456, 0xabc, 0xfff)
        val row = pack12(values)
        val decoded = PackedRawDecoder.decode(
            packed = row + row,
            size = IntSize(4, 2),
            rowStride = 6,
            timestampNs = 2,
            provenance = SourceProvenance.PACKED_RAW12,
        )

        values.forEachIndexed { x, expected ->
            assertEquals(expected, decoded.sample(x, 0))
        }
    }

    @Test
    fun `unpacks RAW14 bit exactly`() {
        val values = intArrayOf(0x001, 0x1234, 0x2aaa, 0x3fff)
        val row = pack14(values)
        val decoded = PackedRawDecoder.decode(
            packed = row + row,
            size = IntSize(4, 2),
            rowStride = 7,
            timestampNs = 3,
            provenance = SourceProvenance.PACKED_RAW14,
        )

        values.forEachIndexed { x, expected ->
            assertEquals(expected, decoded.sample(x, 0))
        }
    }

    private fun pack10(values: IntArray): ByteArray = byteArrayOf(
        (values[0] ushr 2).toByte(),
        (values[1] ushr 2).toByte(),
        (values[2] ushr 2).toByte(),
        (values[3] ushr 2).toByte(),
        (
            (values[0] and 3) or
                ((values[1] and 3) shl 2) or
                ((values[2] and 3) shl 4) or
                ((values[3] and 3) shl 6)
            ).toByte(),
    )

    private fun pack12(values: IntArray): ByteArray = byteArrayOf(
        (values[0] ushr 4).toByte(),
        (values[1] ushr 4).toByte(),
        ((values[0] and 0xf) or ((values[1] and 0xf) shl 4)).toByte(),
        (values[2] ushr 4).toByte(),
        (values[3] ushr 4).toByte(),
        ((values[2] and 0xf) or ((values[3] and 0xf) shl 4)).toByte(),
    )

    private fun pack14(values: IntArray): ByteArray {
        val low = values.map { it and 0x3f }
        return byteArrayOf(
            (values[0] ushr 6).toByte(),
            (values[1] ushr 6).toByte(),
            (values[2] ushr 6).toByte(),
            (values[3] ushr 6).toByte(),
            (low[0] or ((low[1] and 0x3) shl 6)).toByte(),
            ((low[1] ushr 2) or ((low[2] and 0xf) shl 4)).toByte(),
            ((low[2] ushr 4) or (low[3] shl 2)).toByte(),
        )
    }

    private fun com.crudocam.core.RawPlane.sample(x: Int, y: Int): Int {
        val offset = y * rowStride + x * pixelStride
        return (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8)
    }
}
