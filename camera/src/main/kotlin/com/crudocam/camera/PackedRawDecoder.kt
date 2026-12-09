package com.crudocam.camera

import com.crudocam.core.IntRect
import com.crudocam.core.IntSize
import com.crudocam.core.RawByteOrder
import com.crudocam.core.RawPlane
import com.crudocam.core.SourceProvenance
import java.security.MessageDigest

/**
 * Decodes Android's public packed RAW layouts to the single canonical representation used by
 * the rest of CrudoCam: unsigned samples in little-endian 16-bit words.
 */
object PackedRawDecoder {
    fun decode(
        packed: ByteArray,
        size: IntSize,
        crop: IntRect = IntRect(0, 0, size.width, size.height),
        rowStride: Int,
        timestampNs: Long,
        provenance: SourceProvenance,
    ): RawPlane {
        require(provenance in SUPPORTED_FORMATS)
        require(size.width % 4 == 0 && size.height % 2 == 0) {
            "Android packed RAW requires width divisible by 4 and even height"
        }
        val bytesPerGroup = if (provenance == SourceProvenance.PACKED_RAW12) 6 else {
            when (provenance) {
                SourceProvenance.PACKED_RAW10 -> 5
                SourceProvenance.PACKED_RAW14 -> 7
                else -> error("unreachable")
            }
        }
        val pixelsPerGroup = 4
        val minimumRowStride = size.width / pixelsPerGroup * bytesPerGroup
        require(rowStride >= minimumRowStride)
        require(packed.size >= rowStride * size.height)

        val canonical = ByteArray(size.width * size.height * 2)
        for (y in 0 until size.height) {
            var source = y * rowStride
            var x = 0
            while (x < size.width) {
                val destination = (y * size.width + x) * 2
                when (provenance) {
                    SourceProvenance.PACKED_RAW10 -> {
                        val low = packed.u8(source + 4)
                        writeSample(canonical, destination, (packed.u8(source) shl 2) or (low and 0x3))
                        writeSample(
                            canonical,
                            destination + 2,
                            (packed.u8(source + 1) shl 2) or ((low ushr 2) and 0x3),
                        )
                        writeSample(
                            canonical,
                            destination + 4,
                            (packed.u8(source + 2) shl 2) or ((low ushr 4) and 0x3),
                        )
                        writeSample(
                            canonical,
                            destination + 6,
                            (packed.u8(source + 3) shl 2) or ((low ushr 6) and 0x3),
                        )
                    }
                    SourceProvenance.PACKED_RAW12 -> {
                        val firstLow = packed.u8(source + 2)
                        val secondLow = packed.u8(source + 5)
                        writeSample(
                            canonical,
                            destination,
                            (packed.u8(source) shl 4) or (firstLow and 0xf),
                        )
                        writeSample(
                            canonical,
                            destination + 2,
                            (packed.u8(source + 1) shl 4) or (firstLow ushr 4),
                        )
                        writeSample(
                            canonical,
                            destination + 4,
                            (packed.u8(source + 3) shl 4) or (secondLow and 0xf),
                        )
                        writeSample(
                            canonical,
                            destination + 6,
                            (packed.u8(source + 4) shl 4) or (secondLow ushr 4),
                        )
                    }
                    SourceProvenance.PACKED_RAW14 -> {
                        val low01 = packed.u8(source + 4)
                        val low12 = packed.u8(source + 5)
                        val low23 = packed.u8(source + 6)
                        writeSample(
                            canonical,
                            destination,
                            (packed.u8(source) shl 6) or (low01 and 0x3f),
                        )
                        writeSample(
                            canonical,
                            destination + 2,
                            (packed.u8(source + 1) shl 6) or
                                ((low01 ushr 6) and 0x3) or ((low12 and 0xf) shl 2),
                        )
                        writeSample(
                            canonical,
                            destination + 4,
                            (packed.u8(source + 2) shl 6) or
                                ((low12 ushr 4) and 0xf) or ((low23 and 0x3) shl 4),
                        )
                        writeSample(
                            canonical,
                            destination + 6,
                            (packed.u8(source + 3) shl 6) or ((low23 ushr 2) and 0x3f),
                        )
                    }
                }
                source += bytesPerGroup
                x += pixelsPerGroup
            }
        }
        return RawPlane(
            bytes = canonical,
            size = size,
            crop = crop,
            rowStride = size.width * 2,
            pixelStride = 2,
            byteOrder = RawByteOrder.LITTLE_ENDIAN,
            timestampNs = timestampNs,
            sha256 = sha256(packed),
            provenance = provenance,
        )
    }

    private fun writeSample(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value ushr 8).toByte()
    }

    private fun ByteArray.u8(index: Int): Int = this[index].toInt() and 0xff

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private val SUPPORTED_FORMATS = setOf(
        SourceProvenance.PACKED_RAW10,
        SourceProvenance.PACKED_RAW12,
        SourceProvenance.PACKED_RAW14,
    )
}
