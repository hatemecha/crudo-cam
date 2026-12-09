package com.crudocam.pipeline

import com.crudocam.core.CaptureMode
import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.Matrix3Values
import com.crudocam.core.RawMetadata
import com.crudocam.core.RggbGains
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorScienceTest {
    @Test
    fun `white balance uses valid per frame gains`() {
        val resolved = WhiteBalanceResolver.resolve(
            gains = RggbGains(2f, 1.1f, 0.9f, 3f),
            neutralPoint = listOf(0.5, 1.0, 0.25),
        )

        assertEquals(2f, resolved.red, 0f)
        assertEquals(1.1f, resolved.greenEven, 0f)
        assertEquals(0.9f, resolved.greenOdd, 0f)
        assertEquals(3f, resolved.blue, 0f)
    }

    @Test
    fun `white balance falls back to inverse neutral normalized to green`() {
        val resolved = WhiteBalanceResolver.resolve(
            gains = null,
            neutralPoint = listOf(0.5, 1.0, 0.25),
        )

        assertEquals(2f, resolved.red, 0f)
        assertEquals(1f, resolved.greenEven, 0f)
        assertEquals(1f, resolved.greenOdd, 0f)
        assertEquals(4f, resolved.blue, 0f)
    }

    @Test
    fun `forward transform is applied after inverse calibration`() {
        val metadata = metadata(
            calibration = doubleArrayOf(
                2.0, 0.0, 0.0,
                0.0, 4.0, 0.0,
                0.0, 0.0, 5.0,
            ),
            forward = doubleArrayOf(
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0,
            ),
        )

        val result = ColorTransformResolver.resolve(metadata)

        assertArrayEquals(
            doubleArrayOf(
                0.5, 0.0, 0.0,
                0.0, 0.25, 0.0,
                0.0, 0.0, 0.2,
            ),
            result.matrix.values,
            1e-9,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `missing critical color matrices are rejected`() {
        ColorTransformResolver.resolve(
            metadata(
                calibration = null,
                forward = null,
            ),
        )
    }

    @Test
    fun `per frame transform is the primary direct linear sRGB path`() {
        val transform = doubleArrayOf(
            1.2, -0.1, -0.1,
            -0.2, 1.3, -0.1,
            0.0, -0.2, 1.2,
        )
        val result = ColorTransformResolver.resolve(
            metadata(calibration = null, forward = null).copy(
                colorCorrectionTransform = Matrix3Values(transform.toList()),
            ),
        )

        assertArrayEquals(transform, result.matrix.values, 0.0)
        assertEquals(ColorTransformDestination.LINEAR_SRGB, result.destination)
    }

    @Test
    fun `singular per frame transform falls back to validated static matrices`() {
        val result = ColorTransformResolver.resolve(
            metadata(calibration = identity(), forward = identity()).copy(
                colorCorrectionTransform = Matrix3Values(List(9) { 0.0 }),
            ),
        )

        assertEquals(ColorTransformDestination.XYZ_D50, result.destination)
        assertEquals(true, result.warnings.any { it.contains("invalid", ignoreCase = true) })
    }

    private fun metadata(
        calibration: DoubleArray?,
        forward: DoubleArray?,
    ) = RawMetadata(
        cameraId = "0",
        captureMode = CaptureMode.OFFICIAL_RAW,
        sensorTimestampNs = 1,
        frameNumber = 2,
        cfa = ColorFilterArrangement.RGGB,
        blackLevelsRggb = List(4) { 0f },
        whiteLevel = 1023,
        usedDynamicBlackLevel = false,
        usedDynamicWhiteLevel = false,
        colorCorrectionGains = RggbGains(1f, 1f, 1f, 1f),
        neutralColorPointRgb = listOf(1.0, 1.0, 1.0),
        referenceIlluminant1 = 23,
        calibrationTransform1 = calibration?.let { Matrix3Values(it.toList()) },
        colorTransform1 = Matrix3Values(
            listOf(
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0,
            ),
        ),
        forwardMatrix1 = forward?.let { Matrix3Values(it.toList()) },
        sensorOrientationDegrees = 0,
        deviceRotationDegrees = 0,
    )

    private fun identity() = doubleArrayOf(
        1.0, 0.0, 0.0,
        0.0, 1.0, 0.0,
        0.0, 0.0, 1.0,
    )
}
