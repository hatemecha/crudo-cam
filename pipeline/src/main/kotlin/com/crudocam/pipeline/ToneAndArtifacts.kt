package com.crudocam.pipeline

import kotlin.math.pow
import kotlin.math.roundToInt

object SrgbTransfer {
    fun encode(linear: Double): Double {
        val value = linear.coerceAtLeast(0.0)
        return if (value <= 0.0031308) {
            12.92 * value
        } else {
            1.055 * value.pow(1.0 / 2.4) - 0.055
        }
    }
}

/**
 * Exact RGB8 quantizer. The 255 immutable boundaries are inverse-sRGB values at every half-byte
 * rounding point, so the hot path replaces one pow() per channel with eight bounded comparisons.
 */
object Srgb8Transfer {
    private val thresholds = DoubleArray(255) { index ->
        val encoded = (index + 0.5) / 255.0
        var boundary = if (encoded <= 0.04045) {
            encoded / 12.92
        } else {
            ((encoded + 0.055) / 1.055).pow(2.4)
        }
        val upperByte = index + 1
        while (referenceByte(boundary) < upperByte) boundary = Math.nextUp(boundary)
        while (referenceByte(Math.nextDown(boundary)) >= upperByte) {
            boundary = Math.nextDown(boundary)
        }
        boundary
    }

    fun encode(linear: Double): Byte {
        if (linear <= 0.0) return 0
        var low = 0
        var high = thresholds.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (linear < thresholds[middle]) high = middle else low = middle + 1
        }
        return low.toByte()
    }

    private fun referenceByte(linear: Double): Int =
        (SrgbTransfer.encode(linear).coerceIn(0.0, 1.0) * 255.0).roundToInt()
}

object PgmEncoder {
    fun encode16(mosaic: NormalizedMosaic): ByteArray {
        val header = "P5\n${mosaic.width} ${mosaic.height}\n65535\n".encodeToByteArray()
        val output = ByteArray(header.size + mosaic.width * mosaic.height * 2)
        header.copyInto(output)
        var offset = header.size
        for (y in 0 until mosaic.height) {
            for (x in 0 until mosaic.width) {
                val sample = (mosaic.sample(x, y).coerceIn(0.0, 1.0) * 65535.0).roundToInt()
                output[offset++] = ((sample ushr 8) and 0xff).toByte()
                output[offset++] = (sample and 0xff).toByte()
            }
        }
        return output
    }
}
