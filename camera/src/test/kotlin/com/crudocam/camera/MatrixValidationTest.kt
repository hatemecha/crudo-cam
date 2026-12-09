package com.crudocam.camera

import com.crudocam.core.Matrix3Values
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MatrixValidationTest {
    @Test
    fun `reports determinant and placeholder identity separately`() {
        val identity = Matrix3Values(
            listOf(
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0,
            ),
        )

        assertEquals(1.0, determinant(identity.values), 0.0)
        assertEquals(listOf("forwardMatrix1:identity"), validateMatrices(mapOf("forwardMatrix1" to identity)))
    }

    @Test
    fun `marks missing and singular matrices for the capability report`() {
        val singular = Matrix3Values(
            listOf(
                1.0, 2.0, 3.0,
                2.0, 4.0, 6.0,
                0.0, 0.0, 0.0,
            ),
        )

        val result = validateMatrices(
            linkedMapOf(
                "colorTransform1" to singular,
                "colorTransform2" to null,
            ),
        )

        assertTrue("colorTransform1:singular" in result)
        assertTrue("colorTransform2:missing" in result)
    }
}
