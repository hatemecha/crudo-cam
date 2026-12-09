package com.crudocam.pipeline

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Matrix3Test {
    @Test
    fun `inverse multiplied by source is identity`() {
        val matrix = Matrix3(
            doubleArrayOf(
                2.0, 1.0, 0.0,
                0.0, 3.0, 1.0,
                1.0, 0.0, 2.0,
            ),
        )

        val identity = matrix * matrix.inverse()

        assertArrayEquals(
            doubleArrayOf(
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0,
            ),
            identity.values,
            1e-9,
        )
    }

    @Test
    fun `interpolation blends corresponding elements`() {
        val start = Matrix3(DoubleArray(9) { 0.0 })
        val end = Matrix3(DoubleArray(9) { 2.0 })

        val result = start.interpolate(end, 0.25)

        assertArrayEquals(DoubleArray(9) { 0.5 }, result.values, 0.0)
    }

    @Test
    fun `determinant detects a singular matrix`() {
        val matrix = Matrix3(
            doubleArrayOf(
                1.0, 2.0, 3.0,
                2.0, 4.0, 6.0,
                0.0, 1.0, 1.0,
            ),
        )

        assertEquals(0.0, matrix.determinant(), 1e-12)
    }
}

