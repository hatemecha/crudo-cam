package com.crudocam.core

import org.junit.Assert.assertEquals
import org.junit.Test

class CapabilityReportCodecTest {
    @Test
    fun `capability report survives JSON round trip`() {
        val report = CapabilityReport(
            generatedAtEpochMs = 123,
            manufacturer = "Acme",
            model = "Raw Phone",
            buildFingerprint = "fingerprint",
            sdkInt = 37,
            cameras = emptyList(),
            backEndpoint = CameraEndpoint(
                logicalCameraId = "0",
                lensFacing = LensFacing.BACK,
                captureMode = CaptureMode.OFFICIAL_RAW,
                equivalentFocalLengthMm = 26.0,
                sensorAreaMm2 = 40.0,
                reason = "fixture",
            ),
        )

        val restored = CapabilityReportCodec.decode(CapabilityReportCodec.encode(report))

        assertEquals(report, restored)
    }
}
