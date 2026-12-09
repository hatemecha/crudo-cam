package com.crudocam.camera

import com.crudocam.core.CameraCapability
import com.crudocam.core.CaptureMode
import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.LensFacing
import com.crudocam.core.StreamCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EndpointSelectorTest {
    @Test
    fun `main YUV is preferred over a different RAW lens`() {
        val degraded = capability(
            id = "0",
            mode = CaptureMode.DEGRADED_YUV,
            equivalentMm = 26.0,
            sensorArea = 50.0,
        )
        val official = capability(
            id = "1",
            mode = CaptureMode.OFFICIAL_RAW,
            equivalentMm = 28.0,
            sensorArea = 40.0,
        )

        val selected = EndpointSelector.select(listOf(degraded, official), LensFacing.BACK)

        assertEquals("0", selected!!.logicalCameraId)
        assertEquals(CaptureMode.DEGRADED_YUV, selected.captureMode)
    }

    @Test
    fun `physical candidate retains its logical parent for opening`() {
        val physical = capability(
            id = "physical-wide",
            mode = CaptureMode.OFFICIAL_RAW,
            equivalentMm = 25.0,
            sensorArea = 45.0,
            parents = listOf("logical-back"),
        )

        val logical = capability(
            id = "logical-back",
            mode = CaptureMode.DEGRADED_YUV,
            equivalentMm = 30.0,
            sensorArea = 45.0,
        )
        val selected = EndpointSelector.select(listOf(logical, physical), LensFacing.BACK)

        assertEquals("logical-back", selected!!.logicalCameraId)
        assertEquals("physical-wide", selected.physicalCameraId)
    }

    @Test
    fun `degraded camera is selected when it exposes YUV`() {
        val selected = EndpointSelector.select(
            listOf(
                capability(
                    id = "0",
                    mode = CaptureMode.DEGRADED_YUV,
                    equivalentMm = 26.0,
                    sensorArea = 20.0,
                    hasYuv = true,
                ),
            ),
            LensFacing.BACK,
        )

        assertEquals("0", selected!!.logicalCameraId)
        assertEquals(CaptureMode.DEGRADED_YUV, selected.captureMode)
    }

    @Test
    fun `degraded camera without YUV is not selectable`() {
        val selected = EndpointSelector.select(
            listOf(
                capability(
                    id = "0",
                    mode = CaptureMode.DEGRADED_YUV,
                    equivalentMm = 26.0,
                    sensorArea = 20.0,
                    hasYuv = false,
                ),
            ),
            LensFacing.BACK,
        )

        assertNull(selected)
    }

    @Test
    fun `production policy uses explicit YUV when only unannounced RAW is available`() {
        val selected = EndpointSelector.select(
            listOf(
                capability(
                    id = "0",
                    mode = CaptureMode.EXPERIMENTAL_RAW,
                    equivalentMm = 26.0,
                    sensorArea = 20.0,
                    hasYuv = true,
                ),
            ),
            LensFacing.BACK,
            allowExperimentalRaw = false,
        )

        assertEquals(CaptureMode.DEGRADED_YUV, selected!!.captureMode)
    }

    @Test
    fun `front selection ignores depth and NIR cameras`() {
        val depth = capability(
            id = "front-depth",
            mode = CaptureMode.DEGRADED_YUV,
            equivalentMm = 24.0,
            sensorArea = 30.0,
            facing = LensFacing.FRONT,
            cfa = ColorFilterArrangement.NIR,
            extraCapabilities = listOf("DEPTH_OUTPUT"),
        )
        val rgb = capability(
            id = "front-rgb",
            mode = CaptureMode.DEGRADED_YUV,
            equivalentMm = 26.0,
            sensorArea = 20.0,
            facing = LensFacing.FRONT,
        )

        val selected = EndpointSelector.select(listOf(depth, rgb), LensFacing.FRONT)

        assertEquals("front-rgb", selected!!.logicalCameraId)
        assertEquals(LensFacing.FRONT, selected.lensFacing)
    }

    @Test
    fun `front RAW is preferred over YUV for the same main lens`() {
        val yuv = capability(
            id = "front-logical",
            mode = CaptureMode.DEGRADED_YUV,
            equivalentMm = 26.0,
            sensorArea = 25.0,
            facing = LensFacing.FRONT,
        )
        val raw = capability(
            id = "front-raw",
            mode = CaptureMode.OFFICIAL_RAW,
            equivalentMm = 26.5,
            sensorArea = 25.0,
            parents = listOf("front-logical"),
            facing = LensFacing.FRONT,
        )

        val selected = EndpointSelector.select(listOf(yuv, raw), LensFacing.FRONT)

        assertEquals("front-raw", selected!!.physicalCameraId)
        assertEquals(CaptureMode.OFFICIAL_RAW, selected.captureMode)
    }

    @Test
    fun `missing front camera returns null`() {
        val back = capability("back", CaptureMode.DEGRADED_YUV, 26.0, 20.0)

        assertNull(EndpointSelector.select(listOf(back), LensFacing.FRONT))
    }

    private fun capability(
        id: String,
        mode: CaptureMode,
        equivalentMm: Double,
        sensorArea: Double,
        parents: List<String> = emptyList(),
        hasYuv: Boolean = mode == CaptureMode.DEGRADED_YUV,
        facing: LensFacing = LensFacing.BACK,
        cfa: ColorFilterArrangement = ColorFilterArrangement.RGGB,
        extraCapabilities: List<String> = emptyList(),
    ) = CameraCapability(
        cameraId = id,
        parentLogicalCameraIds = parents,
        physicalCameraIds = emptyList(),
        lensFacing = facing,
        hardwareLevel = "FULL",
        cameraVersion = null,
        capabilities = extraCapabilities,
        availableRequestKeys = emptyList(),
        availableResultKeys = emptyList(),
        availableCharacteristicKeys = emptyList(),
        rawStreams = if (mode != CaptureMode.DEGRADED_YUV) {
            listOf(StreamCapability("RAW_SENSOR", 4000, 3000, null, null))
        } else {
            emptyList()
        },
        yuvStreams = if (hasYuv) {
            listOf(StreamCapability("YUV_420_888", 1920, 1080, null, null))
        } else {
            emptyList()
        },
        focalLengthsMm = listOf(4f),
        sensorPhysicalWidthMm = 5f,
        sensorPhysicalHeightMm = 4f,
        cfa = cfa,
        blackLevelsRggb = listOf(0, 0, 0, 0),
        whiteLevel = 1023,
        referenceIlluminant1 = null,
        referenceIlluminant2 = null,
        calibrationTransform1 = null,
        calibrationTransform2 = null,
        colorTransform1 = null,
        colorTransform2 = null,
        forwardMatrix1 = null,
        forwardMatrix2 = null,
        matrixDeterminants = emptyMap(),
        matrixValidation = emptyList(),
        classification = mode,
        classificationReason = "fixture",
    ).copy(
        focalLengthsMm = listOf((equivalentMm * 5.0 / 36.0).toFloat()),
        sensorPhysicalWidthMm = 5f,
        sensorPhysicalHeightMm = (sensorArea / 5.0).toFloat(),
    )
}
