package com.crudocam.pipeline

import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.IntRect
import com.crudocam.core.IntSize
import com.crudocam.core.LensShadingMapData
import com.crudocam.core.RawByteOrder
import com.crudocam.core.RawPlane
import com.crudocam.core.RggbGains
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class BayerPipelineTest {
    @Test
    fun `all four Bayer arrangements map their two by two tile correctly`() {
        assertChannels(ColorFilterArrangement.RGGB, "RGGB")
        assertChannels(ColorFilterArrangement.GRBG, "GRBG")
        assertChannels(ColorFilterArrangement.GBRG, "GBRG")
        assertChannels(ColorFilterArrangement.BGGR, "BGGR")
    }

    @Test
    fun `odd crop offsets preserve the physical Bayer phase`() {
        val reader = RawSampleReader(
            RawPlane(
                bytes = ByteArray(4 * 4 * 2),
                size = IntSize(4, 4),
                crop = IntRect(1, 1, 3, 3),
                rowStride = 8,
                pixelStride = 2,
                byteOrder = RawByteOrder.LITTLE_ENDIAN,
                timestampNs = 1,
                sha256 = "odd-crop",
            ),
        )
        val mosaic = NormalizedMosaic(
            reader = reader,
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = DoubleArray(4),
            whiteLevel = 1023.0,
            gains = RggbGains(1f, 1f, 1f, 1f),
            lensShadingMap = null,
        )

        assertEquals(CfaChannel.BLUE, mosaic.channelAt(0, 0))
        assertEquals(CfaChannel.RED, mosaic.channelAt(1, 1))
    }

    @Test
    fun `normalization applies channel black levels and white balance before demosaic`() {
        val mosaic = NormalizedMosaic(
            reader = readerOf(
                width = 2,
                height = 2,
                values = intArrayOf(200, 300, 400, 500),
            ),
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = doubleArrayOf(100.0, 100.0, 200.0, 100.0),
            whiteLevel = 1100.0,
            gains = RggbGains(2f, 1f, 0.5f, 1f),
            lensShadingMap = null,
        )

        assertEquals(0.2, mosaic.sample(0, 0), 1e-9)
        assertEquals(0.2, mosaic.sample(1, 0), 1e-9)
        assertEquals(1.0 / 9.0, mosaic.sample(0, 1), 1e-9)
        assertEquals(0.4, mosaic.sample(1, 1), 1e-9)
    }

    @Test
    fun `bilinear demosaic preserves spatially constant channel values`() {
        val values = IntArray(36)
        for (y in 0 until 6) {
            for (x in 0 until 6) {
                values[y * 6 + x] = when (BayerPattern.channelAt(ColorFilterArrangement.RGGB, x, y)) {
                    CfaChannel.RED -> 100
                    CfaChannel.GREEN_EVEN, CfaChannel.GREEN_ODD -> 200
                    CfaChannel.BLUE -> 300
                }
            }
        }
        val mosaic = NormalizedMosaic(
            reader = readerOf(6, 6, values),
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = DoubleArray(4),
            whiteLevel = 1000.0,
            gains = RggbGains(1f, 1f, 1f, 1f),
            lensShadingMap = null,
        )

        val rgb = BilinearDemosaicer(mosaic).rgbAt(3, 3)

        assertArrayEquals(doubleArrayOf(0.1, 0.2, 0.3), rgb, 1e-9)
    }

    @Test
    fun `lens shading interpolation uses full sensor coordinates when the RAW is cropped`() {
        val values = IntArray(8) { 500 }
        val bytes = ByteArray(values.size * 2)
        values.forEachIndexed { index, value ->
            bytes[index * 2] = (value and 0xff).toByte()
            bytes[index * 2 + 1] = (value ushr 8).toByte()
        }
        val reader = RawSampleReader(
            RawPlane(
                bytes = bytes,
                size = IntSize(4, 2),
                crop = IntRect(2, 0, 4, 2),
                rowStride = 8,
                pixelStride = 2,
                byteOrder = RawByteOrder.LITTLE_ENDIAN,
                timestampNs = 1,
                sha256 = "crop-fixture",
            ),
        )
        val mosaic = NormalizedMosaic(
            reader = reader,
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = DoubleArray(4),
            whiteLevel = 1000.0,
            gains = RggbGains(1f, 1f, 1f, 1f),
            lensShadingMap = LensShadingMapData(
                width = 2,
                height = 1,
                gainsRggb = listOf(
                    1f, 1f, 1f, 1f,
                    3f, 1f, 1f, 1f,
                ),
            ),
            preCorrectionActiveArray = IntRect(10, 20, 14, 22),
            rawImageSensorRect = IntRect(10, 20, 14, 22),
        )

        assertEquals(7.0 / 6.0, mosaic.sample(0, 0), 1e-9)
    }

    @Test
    fun `lens shading maps active array corners and center with nonzero sensor offset`() {
        val mosaic = NormalizedMosaic(
            reader = readerOf(3, 3, IntArray(9) { 100 }),
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = DoubleArray(4),
            whiteLevel = 100.0,
            gains = RggbGains(1f, 1f, 1f, 1f),
            lensShadingMap = LensShadingMapData(
                width = 2,
                height = 2,
                gainsRggb = listOf(
                    1f, 1f, 1f, 1f,
                    2f, 2f, 2f, 2f,
                    3f, 3f, 3f, 3f,
                    5f, 5f, 5f, 5f,
                ),
            ),
            preCorrectionActiveArray = IntRect(100, 200, 103, 203),
            rawImageSensorRect = IntRect(100, 200, 103, 203),
        )

        assertEquals(1.0, mosaic.sample(0, 0), 0.0)
        assertEquals(5.0, mosaic.sample(2, 2), 0.0)
        assertEquals(2.75, mosaic.sample(1, 1), 1e-9)
    }

    private fun assertChannels(cfa: ColorFilterArrangement, expected: String) {
        val actual = buildString {
            append(BayerPattern.channelAt(cfa, 0, 0).symbol)
            append(BayerPattern.channelAt(cfa, 1, 0).symbol)
            append(BayerPattern.channelAt(cfa, 0, 1).symbol)
            append(BayerPattern.channelAt(cfa, 1, 1).symbol)
        }
        assertEquals(expected, actual)
    }

    private fun readerOf(width: Int, height: Int, values: IntArray): RawSampleReader {
        val bytes = ByteArray(width * height * 2)
        values.forEachIndexed { index, value ->
            bytes[index * 2] = (value and 0xff).toByte()
            bytes[index * 2 + 1] = ((value ushr 8) and 0xff).toByte()
        }
        return RawSampleReader(
            RawPlane(
                bytes = bytes,
                size = IntSize(width, height),
                rowStride = width * 2,
                pixelStride = 2,
                byteOrder = RawByteOrder.LITTLE_ENDIAN,
                timestampNs = 1,
                sha256 = "fixture",
            ),
        )
    }
}
