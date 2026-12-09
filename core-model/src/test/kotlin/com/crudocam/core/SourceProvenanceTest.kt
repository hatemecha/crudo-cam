package com.crudocam.core

import org.junit.Assert.assertThrows
import org.junit.Test

class SourceProvenanceTest {
    @Test
    fun `YUV metadata cannot be relabeled as RAW`() {
        assertThrows(IllegalArgumentException::class.java) {
            YuvMetadata(
                cameraId = "0",
                captureMode = CaptureMode.OFFICIAL_RAW,
                sensorTimestampNs = 1,
                frameNumber = 1,
                sensorOrientationDegrees = 0,
                deviceRotationDegrees = 0,
                dataSpace = 0,
                colorMatrix = YuvColorMatrix.BT601,
                range = YuvRange.LIMITED,
            )
        }
    }

    @Test
    fun `RAW metadata cannot carry OEM YUV provenance`() {
        assertThrows(IllegalArgumentException::class.java) {
            RawMetadata(
                cameraId = "0",
                captureMode = CaptureMode.OFFICIAL_RAW,
                sensorTimestampNs = 1,
                frameNumber = 1,
                cfa = ColorFilterArrangement.RGGB,
                blackLevelsRggb = List(4) { 0f },
                whiteLevel = 1023,
                usedDynamicBlackLevel = true,
                usedDynamicWhiteLevel = true,
                sensorOrientationDegrees = 0,
                deviceRotationDegrees = 0,
                provenance = SourceProvenance.DEGRADED_YUV_OEM,
            )
        }
    }
}
