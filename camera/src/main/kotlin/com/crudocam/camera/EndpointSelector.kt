package com.crudocam.camera

import com.crudocam.core.CameraCapability
import com.crudocam.core.CameraEndpoint
import com.crudocam.core.CaptureMode
import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.LensFacing
import com.crudocam.core.SourceProvenance
import kotlin.math.abs

object EndpointSelector {
    fun select(
        cameras: List<CameraCapability>,
        desiredFacing: LensFacing = LensFacing.BACK,
        allowExperimentalRaw: Boolean = true,
    ): CameraEndpoint? {
        val facingCameras = cameras
            .filter { it.lensFacing == desiredFacing }
            .filter(::isConventionalCamera)
        val mainCamera = facingCameras
            .filter { it.parentLogicalCameraIds.isEmpty() }
            .filter { toCandidate(it, allowExperimentalRaw) != null }
            .sortedWith(
                compareBy<CameraCapability> { focalDistance(equivalentFocalLength(it)) }
                    .thenByDescending { sensorArea(it) ?: 0.0 },
            )
            .firstOrNull()
            ?: return null
        val lensGroup = facingCameras.filter {
            it.cameraId == mainCamera.cameraId ||
                mainCamera.cameraId in it.parentLogicalCameraIds
        }
        val candidates = lensGroup.mapNotNull { toCandidate(it, allowExperimentalRaw) }
        val closestDistance = candidates.minOfOrNull {
            focalDistance(it.endpoint.equivalentFocalLengthMm)
        } ?: return null
        return candidates
            .filter {
                focalDistance(it.endpoint.equivalentFocalLengthMm) <=
                    closestDistance + SAME_MAIN_LENS_TOLERANCE_MM
            }
            .sortedWith(
                compareBy<Candidate> { modePriority(it.endpoint.captureMode) }
                    .thenBy { focalDistance(it.endpoint.equivalentFocalLengthMm) }
                    .thenByDescending { it.endpoint.sensorAreaMm2 ?: 0.0 },
            )
            .firstOrNull()
            ?.endpoint
    }

    private fun toCandidate(
        camera: CameraCapability,
        allowExperimentalRaw: Boolean,
    ): Candidate? {
        val provenance = if (
            camera.classification == CaptureMode.EXPERIMENTAL_RAW &&
            !allowExperimentalRaw
        ) {
            SourceProvenance.DEGRADED_YUV_OEM.takeIf { camera.yuvStreams.isNotEmpty() }
        } else {
            bestProvenance(camera)
        } ?: return null
        val mode = if (provenance == SourceProvenance.DEGRADED_YUV_OEM) {
            CaptureMode.DEGRADED_YUV
        } else {
            camera.classification
        }
        val logicalId = camera.parentLogicalCameraIds.firstOrNull() ?: camera.cameraId
        val physicalId = camera.cameraId.takeIf { camera.parentLogicalCameraIds.isNotEmpty() }
        return Candidate(
            CameraEndpoint(
                logicalCameraId = logicalId,
                physicalCameraId = physicalId,
                lensFacing = camera.lensFacing,
                captureMode = mode,
                equivalentFocalLengthMm = equivalentFocalLength(camera),
                sensorAreaMm2 = sensorArea(camera),
                reason = camera.classificationReason,
                flashCapability = camera.flashCapability,
                sourceProvenance = provenance,
            ),
        )
    }

    private fun bestProvenance(camera: CameraCapability): SourceProvenance? {
        val formats = camera.rawStreams.map { it.format }.toSet()
        val raw = when {
            "RAW_SENSOR" in formats -> SourceProvenance.OFFICIAL_RAW_SENSOR
            "RAW10" in formats -> SourceProvenance.PACKED_RAW10
            "RAW12" in formats -> SourceProvenance.PACKED_RAW12
            "RAW14" in formats -> SourceProvenance.PACKED_RAW14
            else -> null
        }
        if (raw != null && camera.classification != CaptureMode.DEGRADED_YUV) return raw
        return SourceProvenance.DEGRADED_YUV_OEM.takeIf { camera.yuvStreams.isNotEmpty() }
    }

    private fun equivalentFocalLength(camera: CameraCapability): Double? {
        val sensorWidth = camera.sensorPhysicalWidthMm?.toDouble()?.takeIf { it > 0.0 }
        val focalLength = camera.focalLengthsMm.firstOrNull()?.toDouble()?.takeIf { it > 0.0 }
        return if (sensorWidth != null && focalLength != null) focalLength * 36.0 / sensorWidth else null
    }

    private fun sensorArea(camera: CameraCapability): Double? =
        camera.sensorPhysicalWidthMm?.toDouble()?.let { width ->
            camera.sensorPhysicalHeightMm?.toDouble()?.let { height -> width * height }
        }

    private fun focalDistance(equivalent: Double?): Double =
        equivalent?.let { abs(it - TARGET_EQUIVALENT_MM) } ?: UNKNOWN_FOCAL_PENALTY

    private fun modePriority(mode: CaptureMode): Int = when (mode) {
        CaptureMode.OFFICIAL_RAW -> 0
        CaptureMode.EXPERIMENTAL_RAW -> 1
        CaptureMode.DEGRADED_YUV -> 2
    }

    private fun isConventionalCamera(camera: CameraCapability): Boolean {
        if (camera.yuvStreams.isEmpty() && camera.rawStreams.none { it.format != "RAW_PRIVATE" }) {
            return false
        }
        if ("SECURE_IMAGE_DATA" in camera.capabilities) return false
        if ("DEPTH_OUTPUT" in camera.capabilities && camera.cfa in setOf(
                ColorFilterArrangement.MONO,
                ColorFilterArrangement.NIR,
                ColorFilterArrangement.UNKNOWN,
            )
        ) {
            return false
        }
        return camera.cfa !in setOf(ColorFilterArrangement.NIR, ColorFilterArrangement.MONO)
    }

    private data class Candidate(val endpoint: CameraEndpoint)

    private const val TARGET_EQUIVALENT_MM = 26.0
    private const val SAME_MAIN_LENS_TOLERANCE_MM = 3.0
    private const val UNKNOWN_FOCAL_PENALTY = 1_000.0
}
