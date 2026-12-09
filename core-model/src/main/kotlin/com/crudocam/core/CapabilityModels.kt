package com.crudocam.core

import kotlinx.serialization.Serializable

@Serializable
data class StreamCapability(
    val format: String,
    val width: Int,
    val height: Int,
    val minimumFrameDurationNs: Long?,
    val stallDurationNs: Long?,
)

@Serializable
data class CameraEndpoint(
    val logicalCameraId: String,
    val physicalCameraId: String? = null,
    val lensFacing: LensFacing,
    val captureMode: CaptureMode,
    val equivalentFocalLengthMm: Double?,
    val sensorAreaMm2: Double?,
    val reason: String,
    val flashCapability: FlashCapability = FlashCapability(),
    val sourceProvenance: SourceProvenance = when (captureMode) {
        CaptureMode.OFFICIAL_RAW -> SourceProvenance.OFFICIAL_RAW_SENSOR
        CaptureMode.EXPERIMENTAL_RAW -> SourceProvenance.EXPERIMENTAL_VENDOR_RAW
        CaptureMode.DEGRADED_YUV -> SourceProvenance.DEGRADED_YUV_OEM
    },
) {
    init {
        require(
            captureMode == CaptureMode.DEGRADED_YUV ==
                (sourceProvenance == SourceProvenance.DEGRADED_YUV_OEM),
        ) { "Capture mode and source provenance disagree" }
    }
}

@Serializable
data class CameraCapability(
    val cameraId: String,
    val parentLogicalCameraIds: List<String>,
    val physicalCameraIds: List<String>,
    val lensFacing: LensFacing,
    val hardwareLevel: String,
    val cameraVersion: String?,
    val capabilities: List<String>,
    val availableRequestKeys: List<String>,
    val availableResultKeys: List<String>,
    val availableCharacteristicKeys: List<String>,
    val rawStreams: List<StreamCapability>,
    val yuvStreams: List<StreamCapability>,
    val focalLengthsMm: List<Float>,
    val sensorPhysicalWidthMm: Float?,
    val sensorPhysicalHeightMm: Float?,
    val cfa: ColorFilterArrangement,
    val blackLevelsRggb: List<Int>?,
    val whiteLevel: Int?,
    val referenceIlluminant1: Int?,
    val referenceIlluminant2: Int?,
    val calibrationTransform1: Matrix3Values?,
    val calibrationTransform2: Matrix3Values?,
    val colorTransform1: Matrix3Values?,
    val colorTransform2: Matrix3Values?,
    val forwardMatrix1: Matrix3Values?,
    val forwardMatrix2: Matrix3Values?,
    val matrixDeterminants: Map<String, Double?>,
    val matrixValidation: List<String>,
    val classification: CaptureMode,
    val classificationReason: String,
    val flashCapability: FlashCapability = FlashCapability(),
)

@Serializable
data class RuntimeValidation(
    val cameraId: String,
    val physicalCameraId: String? = null,
    val operation: String,
    val outcome: String,
    val details: String,
    val timings: List<StageTiming> = emptyList(),
)

@Serializable
data class CapabilityReport(
    val schemaVersion: Int = 3,
    val generatedAtEpochMs: Long,
    val manufacturer: String,
    val model: String,
    val buildFingerprint: String,
    val sdkInt: Int,
    val cameras: List<CameraCapability>,
    val backEndpoint: CameraEndpoint? = null,
    val frontEndpoint: CameraEndpoint? = null,
    val activeEndpoint: CameraEndpoint? = backEndpoint,
    val runtimeValidations: List<RuntimeValidation> = emptyList(),
)
