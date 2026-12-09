package com.crudocam.pipeline

import com.crudocam.core.CaptureMode
import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.IntSize
import com.crudocam.core.LensFacing
import com.crudocam.core.Matrix3Values
import com.crudocam.core.PipelineConfig
import com.crudocam.core.RawByteOrder
import com.crudocam.core.RawMetadata
import com.crudocam.core.RawPlane
import com.crudocam.core.RggbGains
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RawPipelineEquivalenceTest {
    @Test
    fun `fused transform is byte exact for rotations mirror facing and odd dimensions`() {
        listOf(5 to 7, 6 to 8).forEach { (width, height) ->
            listOf(LensFacing.BACK, LensFacing.FRONT).forEach { facing ->
                listOf(false, true).forEach { mirror ->
                    listOf(0, 90, 180, 270).forEach { deviceRotation ->
                        val (raw, metadata) = fixture(
                            width,
                            height,
                            facing,
                            mirror,
                            deviceRotation,
                        )
                        val config = PipelineConfig(outputMaxMegapixels = 0.000020)
                        val reference = RawPipeline(RawPipelineImplementation.REFERENCE)
                            .process(raw, metadata, config)
                        val optimized = RawPipeline(RawPipelineImplementation.OPTIMIZED_SERIAL)
                            .process(raw, metadata, config)

                        assertEquals(reference.width, optimized.width)
                        assertEquals(reference.height, optimized.height)
                        assertEquals(reference.rgbSha256, optimized.rgbSha256)
                        assertArrayEquals(reference.rgb8, optimized.rgb8)
                    }
                }
            }
        }
    }

    private fun fixture(
        width: Int,
        height: Int,
        facing: LensFacing,
        mirror: Boolean,
        deviceRotation: Int,
    ): Pair<RawPlane, RawMetadata> {
        val bytes = ByteArray(width * height * 2)
        repeat(width * height) { pixel ->
            val value = (pixel * 977 + 131) and 0xffff
            bytes[pixel * 2] = value.toByte()
            bytes[pixel * 2 + 1] = (value ushr 8).toByte()
        }
        val timestamp = width * 10_000L + height
        return RawPlane(
            bytes = bytes,
            size = IntSize(width, height),
            rowStride = width * 2,
            pixelStride = 2,
            byteOrder = RawByteOrder.LITTLE_ENDIAN,
            timestampNs = timestamp,
            sha256 = "fixture-$width-$height",
        ) to RawMetadata(
            cameraId = "fixture",
            captureMode = CaptureMode.OFFICIAL_RAW,
            sensorTimestampNs = timestamp,
            frameNumber = 1,
            cfa = if (width and 1 == 0) ColorFilterArrangement.RGGB
            else ColorFilterArrangement.GBRG,
            blackLevelsRggb = listOf(64f, 65f, 66f, 67f),
            whiteLevel = 65_535,
            usedDynamicBlackLevel = true,
            usedDynamicWhiteLevel = true,
            colorCorrectionGains = RggbGains(1f, 1f, 1f, 1f),
            colorCorrectionTransform = Matrix3Values(
                listOf(
                    1.01, -0.01, 0.0,
                    0.0, 0.99, 0.01,
                    -0.01, 0.0, 1.01,
                ),
            ),
            sensorOrientationDegrees = 90,
            deviceRotationDegrees = deviceRotation,
            lensFacing = facing,
            previewMirrored = facing == LensFacing.FRONT,
            outputMirrored = mirror,
        )
    }
}
