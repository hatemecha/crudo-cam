package com.crudocam.pipeline

import kotlin.math.pow
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Test

class Srgb8TransferTest {
    @Test
    fun `threshold transfer is byte exact across 16-bit linear domain`() {
        for (sample in 0..65_535) {
            val linear = sample / 65_535.0
            assertEquals(reference(linear), Srgb8Transfer.encode(linear))
        }
    }

    @Test
    fun `threshold boundaries match reference immediately below at and above`() {
        for (index in 0 until 255) {
            val encoded = (index + 0.5) / 255.0
            val linear = if (encoded <= 0.04045) {
                encoded / 12.92
            } else {
                ((encoded + 0.055) / 1.055).pow(2.4)
            }
            listOf(Math.nextDown(linear), linear, Math.nextUp(linear)).forEach { sample ->
                assertEquals(
                    "boundary=$index sample=$sample",
                    reference(sample),
                    Srgb8Transfer.encode(sample),
                )
            }
        }
    }

    private fun reference(linear: Double): Byte =
        (SrgbTransfer.encode(linear).coerceIn(0.0, 1.0) * 255.0).roundToInt().toByte()
}
