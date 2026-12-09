package com.crudocam.pipeline

import com.crudocam.core.CaptureMode
import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.IntSize
import com.crudocam.core.Matrix3Values
import com.crudocam.core.PipelineConfig
import com.crudocam.core.RawByteOrder
import com.crudocam.core.RawMetadata
import com.crudocam.core.RawPlane
import com.crudocam.core.RggbGains
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RawPipelineTest {
    @Test
    fun `process creates deterministic RGB evidence from the matching RAW capture`() {
        val width = 6
        val height = 6
        val bytes = ByteArray(width * height * 2)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val value = when (BayerPattern.channelAt(ColorFilterArrangement.RGGB, x, y)) {
                    CfaChannel.RED -> 100
                    CfaChannel.GREEN_EVEN, CfaChannel.GREEN_ODD -> 200
                    CfaChannel.BLUE -> 300
                }
                val index = (y * width + x) * 2
                bytes[index] = (value and 0xff).toByte()
                bytes[index + 1] = (value ushr 8).toByte()
            }
        }
        val raw = RawPlane(
            bytes = bytes,
            size = IntSize(width, height),
            rowStride = width * 2,
            pixelStride = 2,
            byteOrder = RawByteOrder.LITTLE_ENDIAN,
            timestampNs = 123,
            sha256 = "source-hash",
        )
        val xyzD50ToSrgb = Matrix3(
            doubleArrayOf(
                3.1341359569958707, -1.6173863321612538, -0.4906619460083532,
                -0.978795502912089, 1.916254567259524, 0.0334427311613195,
                0.07195537988411677, -0.2289768264158322, 1.405386058324125,
            ),
        )
        val metadata = RawMetadata(
            cameraId = "0",
            captureMode = CaptureMode.OFFICIAL_RAW,
            sensorTimestampNs = 123,
            frameNumber = 9,
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = List(4) { 0f },
            whiteLevel = 1000,
            usedDynamicBlackLevel = false,
            usedDynamicWhiteLevel = false,
            colorCorrectionGains = RggbGains(1f, 1f, 1f, 1f),
            neutralColorPointRgb = listOf(1.0, 1.0, 1.0),
            referenceIlluminant1 = 23,
            calibrationTransform1 = Matrix3Values(identity()),
            colorTransform1 = Matrix3Values(identity()),
            forwardMatrix1 = Matrix3Values(xyzD50ToSrgb.inverse().values.toList()),
            sensorOrientationDegrees = 0,
            deviceRotationDegrees = 0,
        )

        val output = RawPipeline().process(
            raw = raw,
            metadata = metadata,
            config = PipelineConfig(
                outputMaxMegapixels = 12.0,
                emitDebugArtifacts = true,
            ),
        )

        assertEquals(width, output.width)
        assertEquals(height, output.height)
        assertEquals(width * height * 3, output.rgb8.size)
        assertEquals("source-hash", output.sourceSha256)
        assertNotEquals("source-hash", output.rgbSha256)
        assertTrue(output.rgbSha256.matches(Regex("[0-9a-f]{64}")))
        assertTrue(output.warnings.any { it.contains("lens shading", ignoreCase = true) })
        assertTrue(output.debugPgm16!!.isNotEmpty())
        assertEquals(width * height, output.debugMosaic8!!.size)
        val expectedRgb = ByteArray(width * height * 3)
        repeat(width * height) { pixel ->
            expectedRgb[pixel * 3] = 89
            expectedRgb[pixel * 3 + 1] = 124
            expectedRgb[pixel * 3 + 2] = 149.toByte()
        }
        assertArrayEquals(expectedRgb, output.rgb8)
        val expectedMosaic = ByteArray(width * height) { index ->
            val x = index % width
            val y = index / width
            when (BayerPattern.channelAt(ColorFilterArrangement.RGGB, x, y)) {
                CfaChannel.RED -> 26
                CfaChannel.GREEN_EVEN, CfaChannel.GREEN_ODD -> 51
                CfaChannel.BLUE -> 77
            }.toByte()
        }
        assertArrayEquals(expectedMosaic, output.debugMosaic8)
    }

    @Test
    fun `same RAW metadata and config always produce identical RGB`() {
        val raw = RawPlane(
            bytes = ByteArray(8 * 8 * 2) { index -> (index * 17).toByte() },
            size = IntSize(8, 8),
            rowStride = 16,
            pixelStride = 2,
            byteOrder = RawByteOrder.LITTLE_ENDIAN,
            timestampNs = 55,
            sha256 = "deterministic-source",
        )
        val metadata = RawMetadata(
            cameraId = "0",
            captureMode = CaptureMode.OFFICIAL_RAW,
            sensorTimestampNs = 55,
            frameNumber = 1,
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = List(4) { 0f },
            whiteLevel = 65535,
            usedDynamicBlackLevel = true,
            usedDynamicWhiteLevel = true,
            colorCorrectionGains = RggbGains(1f, 1f, 1f, 1f),
            colorCorrectionTransform = Matrix3Values(identity()),
            sensorOrientationDegrees = 0,
            deviceRotationDegrees = 0,
        )
        val config = PipelineConfig(outputMaxMegapixels = 0.000016)

        val first = RawPipeline().process(raw, metadata, config)
        val second = RawPipeline().process(raw, metadata, config)

        assertArrayEquals(first.rgb8, second.rgb8)
        assertEquals(first.rgbSha256, second.rgbSha256)
    }

    @Test
    fun `area downsample suppresses high frequency tile aliasing`() {
        val width = 8
        val height = 8
        val bytes = ByteArray(width * height * 2)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val value = if (((x / 2) + (y / 2)) and 1 == 0) 0 else 1000
                val offset = (y * width + x) * 2
                bytes[offset] = value.toByte()
                bytes[offset + 1] = (value ushr 8).toByte()
            }
        }
        val raw = RawPlane(
            bytes = bytes,
            size = IntSize(width, height),
            rowStride = width * 2,
            pixelStride = 2,
            byteOrder = RawByteOrder.LITTLE_ENDIAN,
            timestampNs = 90,
            sha256 = "high-frequency",
        )
        val metadata = RawMetadata(
            cameraId = "0",
            captureMode = CaptureMode.OFFICIAL_RAW,
            sensorTimestampNs = 90,
            frameNumber = 1,
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = List(4) { 0f },
            whiteLevel = 1000,
            usedDynamicBlackLevel = true,
            usedDynamicWhiteLevel = true,
            colorCorrectionGains = RggbGains(1f, 1f, 1f, 1f),
            colorCorrectionTransform = Matrix3Values(identity()),
            sensorOrientationDegrees = 0,
            deviceRotationDegrees = 0,
        )

        val output = RawPipeline().process(
            raw,
            metadata,
            PipelineConfig(outputMaxMegapixels = 0.000004),
        )

        assertEquals(2, output.width)
        assertEquals(2, output.height)
        for (channel in 0..2) {
            val values = (0 until 4).map { output.rgb8[it * 3 + channel].toInt() and 0xff }
            assertTrue("channel $channel aliased: $values", values.max() - values.min() < 20)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `process rejects metadata from a different sensor timestamp`() {
        val raw = RawPlane(
            bytes = byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0),
            size = IntSize(2, 2),
            rowStride = 4,
            pixelStride = 2,
            byteOrder = RawByteOrder.LITTLE_ENDIAN,
            timestampNs = 1,
            sha256 = "source",
        )
        val metadata = RawMetadata(
            cameraId = "0",
            captureMode = CaptureMode.OFFICIAL_RAW,
            sensorTimestampNs = 2,
            frameNumber = 1,
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = List(4) { 0f },
            whiteLevel = 1023,
            usedDynamicBlackLevel = false,
            usedDynamicWhiteLevel = false,
            sensorOrientationDegrees = 0,
            deviceRotationDegrees = 0,
        )

        RawPipeline().process(raw, metadata, PipelineConfig())
    }

    private fun identity() = listOf(
        1.0, 0.0, 0.0,
        0.0, 1.0, 0.0,
        0.0, 0.0, 1.0,
    )
}
