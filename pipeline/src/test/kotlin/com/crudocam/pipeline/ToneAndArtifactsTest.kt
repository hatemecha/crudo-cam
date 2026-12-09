package com.crudocam.pipeline

import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.IntSize
import com.crudocam.core.RawByteOrder
import com.crudocam.core.RawPlane
import com.crudocam.core.RggbGains
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToneAndArtifactsTest {
    @Test
    fun `sRGB transfer follows its linear and exponential branches`() {
        assertEquals(0.02584, SrgbTransfer.encode(0.002), 1e-9)
        assertEquals(0.735356983, SrgbTransfer.encode(0.5), 1e-8)
    }

    @Test
    fun `PGM artifact stores normalized samples as big endian sixteen bit values`() {
        val bytes = byteArrayOf(0, 0, -1, 3)
        val mosaic = NormalizedMosaic(
            reader = RawSampleReader(
                RawPlane(
                    bytes = bytes,
                    size = IntSize(2, 1),
                    rowStride = 4,
                    pixelStride = 2,
                    byteOrder = RawByteOrder.LITTLE_ENDIAN,
                    timestampNs = 1,
                    sha256 = "fixture",
                ),
            ),
            cfa = ColorFilterArrangement.RGGB,
            blackLevelsRggb = DoubleArray(4),
            whiteLevel = 1023.0,
            gains = RggbGains(1f, 1f, 1f, 1f),
            lensShadingMap = null,
        )

        val pgm = PgmEncoder.encode16(mosaic)
        val header = "P5\n2 1\n65535\n".encodeToByteArray()

        assertTrue(pgm.copyOfRange(0, header.size).contentEquals(header))
        assertArrayEquals(
            byteArrayOf(0, 0, -1, -1),
            pgm.copyOfRange(header.size, pgm.size),
        )
    }
}
