package com.crudocam.pipeline

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RgbRotatorTest {
    private val source = byteArrayOf(
        1, 0, 0, 2, 0, 0,
        3, 0, 0, 4, 0, 0,
        5, 0, 0, 6, 0, 0,
    )

    @Test
    fun `rotates rectangular RGB clockwise by 90 degrees`() {
        val rotated = RgbRotator.rotate(source, width = 2, height = 3, degrees = 90)

        assertEquals(3, rotated.width)
        assertEquals(2, rotated.height)
        assertArrayEquals(
            redPixels(5, 3, 1, 6, 4, 2),
            rotated.bytes,
        )
    }

    @Test
    fun `rotates rectangular RGB by 270 degrees`() {
        val rotated = RgbRotator.rotate(source, width = 2, height = 3, degrees = 270)

        assertArrayEquals(
            redPixels(2, 4, 6, 1, 3, 5),
            rotated.bytes,
        )
    }

    @Test
    fun `mirrors RGB horizontally without changing dimensions`() {
        val mirrored = RgbRotator.transform(
            source,
            width = 2,
            height = 3,
            degrees = 0,
            mirrorHorizontally = true,
        )

        assertEquals(2, mirrored.width)
        assertEquals(3, mirrored.height)
        assertArrayEquals(redPixels(2, 1, 4, 3, 6, 5), mirrored.bytes)
    }

    private fun redPixels(vararg values: Int): ByteArray =
        values.flatMap { listOf(it.toByte(), 0, 0) }.toByteArray()
}
