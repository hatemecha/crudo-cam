package com.crudocam.pipeline

import com.crudocam.core.IntRect
import com.crudocam.core.IntSize
import com.crudocam.core.YuvColorMatrix
import com.crudocam.core.YuvFrame
import com.crudocam.core.YuvPlane
import com.crudocam.core.YuvRange
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YuvPipelineTest {
    @Test
    fun `reads planar YUV with row padding and chroma pixel stride`() {
        val frame = YuvFrame(
            size = IntSize(4, 2),
            crop = IntRect(2, 0, 4, 2),
            y = YuvPlane(
                bytes = byteArrayOf(
                    10, 20, 30, 40, 99, 99,
                    50, 60, 70, 80, 88, 88,
                ),
                rowStride = 6,
                pixelStride = 1,
            ),
            u = YuvPlane(
                bytes = byteArrayOf(100, 9, 110, 9),
                rowStride = 4,
                pixelStride = 2,
            ),
            v = YuvPlane(
                bytes = byteArrayOf(120, 8, 130.toByte(), 8),
                rowStride = 4,
                pixelStride = 2,
            ),
            timestampNs = 1,
            sha256 = "fixture",
            colorMatrix = YuvColorMatrix.BT601,
            range = YuvRange.FULL,
        )

        val reader = YuvSampleReader(frame)

        assertEquals(30, reader.y(0, 0))
        assertEquals(80, reader.y(1, 1))
        assertEquals(110, reader.u(0, 0))
        assertEquals(130, reader.v(1, 1))
    }

    @Test
    fun `converts BT601 full range red to RGB8`() {
        val output = YuvPipeline().process(
            frame(
                y = 76,
                u = 85,
                v = 255,
                matrix = YuvColorMatrix.BT601,
                range = YuvRange.FULL,
            ),
            sensorOrientationDegrees = 0,
            deviceRotationDegrees = 0,
        )

        assertTrue((output.rgb8[0].toInt() and 0xff) >= 253)
        assertTrue((output.rgb8[1].toInt() and 0xff) <= 2)
        assertTrue((output.rgb8[2].toInt() and 0xff) <= 2)
        assertTrue(output.warnings.any { it.contains("ISP", ignoreCase = true) })
    }

    @Test
    fun `maps limited range black and white to full RGB`() {
        val black = YuvPipeline().process(
            frame(16, 128, 128, YuvColorMatrix.BT709, YuvRange.LIMITED),
            0,
            0,
        )
        val white = YuvPipeline().process(
            frame(235, 128, 128, YuvColorMatrix.BT709, YuvRange.LIMITED),
            0,
            0,
        )

        assertArrayEquals(ByteArray(12), black.rgb8)
        assertArrayEquals(ByteArray(12) { 255.toByte() }, white.rgb8)
    }

    @Test
    fun `physically rotates degraded output before JPEG`() {
        val output = YuvPipeline().process(
            frame(
                y = 128,
                u = 128,
                v = 128,
                matrix = YuvColorMatrix.BT601,
                range = YuvRange.FULL,
                width = 4,
                height = 2,
            ),
            sensorOrientationDegrees = 90,
            deviceRotationDegrees = 0,
        )

        assertEquals(2, output.width)
        assertEquals(4, output.height)
        assertEquals(listOf("yuv_to_rgb_and_transform"), output.timings.map { it.stage })
    }

    @Test
    fun `mirror is applied during conversion without a second rotate stage`() {
        val frame = YuvFrame(
            size = IntSize(2, 2),
            y = YuvPlane(byteArrayOf(16, 235.toByte(), 16, 235.toByte()), 2, 1),
            u = YuvPlane(byteArrayOf(128.toByte()), 1, 1),
            v = YuvPlane(byteArrayOf(128.toByte()), 1, 1),
            timestampNs = 8,
            sha256 = "mirror-fixture",
            colorMatrix = YuvColorMatrix.BT601,
            range = YuvRange.LIMITED,
        )

        val output = YuvPipeline().process(
            frame,
            sensorOrientationDegrees = 0,
            deviceRotationDegrees = 0,
            outputMirrored = true,
        )

        assertArrayEquals(
            byteArrayOf(
                -1, -1, -1, 0, 0, 0,
                -1, -1, -1, 0, 0, 0,
            ),
            output.rgb8,
        )
        assertEquals(listOf("yuv_to_rgb_and_transform"), output.timings.map { it.stage })
    }

    private fun frame(
        y: Int,
        u: Int,
        v: Int,
        matrix: YuvColorMatrix,
        range: YuvRange,
        width: Int = 2,
        height: Int = 2,
    ) = YuvFrame(
        size = IntSize(width, height),
        y = YuvPlane(ByteArray(width * height) { y.toByte() }, width, 1),
        u = YuvPlane(
            ByteArray((width / 2) * (height / 2)) { u.toByte() },
            width / 2,
            1,
        ),
        v = YuvPlane(
            ByteArray((width / 2) * (height / 2)) { v.toByte() },
            width / 2,
            1,
        ),
        timestampNs = 7,
        sha256 = "fixture-yuv",
        colorMatrix = matrix,
        range = range,
    )
}
