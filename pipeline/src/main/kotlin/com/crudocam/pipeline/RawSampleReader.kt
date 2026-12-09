package com.crudocam.pipeline

import com.crudocam.core.RawByteOrder
import com.crudocam.core.RawPlane

class RawSampleReader(
    private val plane: RawPlane,
) {
    val width: Int = plane.crop.width
    val height: Int = plane.crop.height
    val fullWidth: Int = plane.size.width
    val fullHeight: Int = plane.size.height
    val sourceOffsetX: Int = plane.crop.left
    val sourceOffsetY: Int = plane.crop.top
    private val baseOffset = sourceOffsetY * plane.rowStride + sourceOffsetX * plane.pixelStride
    private val decoder: Raw16Decoder = when (plane.byteOrder) {
        RawByteOrder.LITTLE_ENDIAN -> Raw16LittleEndianDecoder
        RawByteOrder.BIG_ENDIAN -> Raw16BigEndianDecoder
    }

    init {
        require(plane.crop.left >= 0 && plane.crop.top >= 0)
        require(plane.crop.right <= plane.size.width && plane.crop.bottom <= plane.size.height)
        require(width > 0 && height > 0)
        require(plane.pixelStride >= 2)
        require(plane.rowStride >= plane.size.width * plane.pixelStride)

        val finalOffset = sampleOffset(width - 1, height - 1)
        require(finalOffset + 1 < plane.bytes.size) {
            "RAW buffer is shorter than the declared layout"
        }
    }

    fun read(x: Int, y: Int): Int {
        val offset = sampleOffset(x, y)
        return decoder.read(plane.bytes, offset)
    }

    private fun sampleOffset(x: Int, y: Int): Int =
        baseOffset + y * plane.rowStride + x * plane.pixelStride

    private sealed interface Raw16Decoder {
        fun read(bytes: ByteArray, offset: Int): Int
    }

    private data object Raw16LittleEndianDecoder : Raw16Decoder {
        override fun read(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)
    }

    private data object Raw16BigEndianDecoder : Raw16Decoder {
        override fun read(bytes: ByteArray, offset: Int): Int =
            ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)
    }
}
