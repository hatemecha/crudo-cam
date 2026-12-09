package com.crudocam.core

import kotlinx.serialization.Serializable

@Serializable
enum class CaptureMode {
    OFFICIAL_RAW,
    EXPERIMENTAL_RAW,
    DEGRADED_YUV,
}

@Serializable
enum class LensFacing { BACK, FRONT, EXTERNAL, UNKNOWN }

@Serializable
enum class UserFlashMode { OFF, AUTO, ON, SCREEN }

@Serializable
enum class FlashSource { NONE, HARDWARE, SCREEN }

@Serializable
enum class ResolvedFlashMode {
    OFF,
    HARDWARE_AUTO_AE,
    HARDWARE_ALWAYS_AE,
    HARDWARE_SINGLE_FALLBACK,
    SCREEN_EXTERNAL_AE,
    SCREEN_FRESH_THREE_A,
}

@Serializable
data class FlashCapability(
    val hardwareAvailable: Boolean = false,
    val autoAeSupported: Boolean = false,
    val alwaysAeSupported: Boolean = false,
    val externalAeSupported: Boolean = false,
    val flashModeSupported: Boolean = false,
    val aePrecaptureTriggerSupported: Boolean = false,
    val flashStateReported: Boolean = false,
    val singleStrengthMax: Int? = null,
    val singleStrengthDefault: Int? = null,
    val torchStrengthMax: Int? = null,
    val torchStrengthDefault: Int? = null,
    val availableAeModes: List<String> = emptyList(),
)

@Serializable
data class ResolvedFlashPolicy(
    val mode: ResolvedFlashMode,
    val source: FlashSource,
    val requiresPrecapture: Boolean,
    val usesAeFlashMode: Boolean,
    val usesFallback: Boolean = false,
)

object FlashCapturePolicy {
    fun resolve(
        userMode: UserFlashMode,
        capability: FlashCapability,
        lensFacing: LensFacing,
    ): ResolvedFlashPolicy = when {
        userMode == UserFlashMode.OFF -> off()
        userMode == UserFlashMode.SCREEN && lensFacing == LensFacing.FRONT &&
            !capability.hardwareAvailable -> ResolvedFlashPolicy(
            if (capability.externalAeSupported) ResolvedFlashMode.SCREEN_EXTERNAL_AE
            else ResolvedFlashMode.SCREEN_FRESH_THREE_A,
            FlashSource.SCREEN,
            requiresPrecapture = true,
            usesAeFlashMode = capability.externalAeSupported,
            usesFallback = !capability.externalAeSupported,
        )
        capability.hardwareAvailable && userMode == UserFlashMode.AUTO &&
            capability.autoAeSupported -> ResolvedFlashPolicy(
            ResolvedFlashMode.HARDWARE_AUTO_AE,
            FlashSource.HARDWARE,
            requiresPrecapture = true,
            usesAeFlashMode = true,
        )
        capability.hardwareAvailable && userMode == UserFlashMode.ON &&
            capability.alwaysAeSupported -> ResolvedFlashPolicy(
            ResolvedFlashMode.HARDWARE_ALWAYS_AE,
            FlashSource.HARDWARE,
            requiresPrecapture = true,
            usesAeFlashMode = true,
        )
        capability.hardwareAvailable && userMode == UserFlashMode.ON &&
            capability.flashModeSupported && capability.aePrecaptureTriggerSupported ->
            ResolvedFlashPolicy(
                ResolvedFlashMode.HARDWARE_SINGLE_FALLBACK,
                FlashSource.HARDWARE,
                requiresPrecapture = true,
                usesAeFlashMode = false,
                usesFallback = true,
            )
        else -> off()
    }

    private fun off() = ResolvedFlashPolicy(
        ResolvedFlashMode.OFF,
        FlashSource.NONE,
        requiresPrecapture = false,
        usesAeFlashMode = false,
    )
}

object CameraOrientation {
    fun relativeRotation(
        sensorOrientation: Int,
        deviceRotation: Int,
        lensFacing: LensFacing,
    ): Int {
        require(sensorOrientation % 90 == 0 && deviceRotation % 90 == 0)
        val sign = if (lensFacing == LensFacing.FRONT) 1 else -1
        return (sensorOrientation - deviceRotation * sign + 360) % 360
    }

    fun shouldMirrorPreview(lensFacing: LensFacing): Boolean = lensFacing == LensFacing.FRONT

    fun shouldMirrorOutput(lensFacing: LensFacing, saveAsPreviewed: Boolean): Boolean =
        lensFacing == LensFacing.FRONT && saveAsPreviewed
}

@Serializable
enum class SourceProvenance {
    OFFICIAL_RAW_SENSOR,
    PACKED_RAW10,
    PACKED_RAW12,
    PACKED_RAW14,
    EXPERIMENTAL_VENDOR_RAW,
    DEGRADED_YUV_OEM,
    ;

    val isDirectRaw: Boolean
        get() = this != EXPERIMENTAL_VENDOR_RAW && this != DEGRADED_YUV_OEM
}

@Serializable
enum class ColorFilterArrangement {
    RGGB,
    GRBG,
    GBRG,
    BGGR,
    RGB,
    MONO,
    NIR,
    UNKNOWN,
}

@Serializable
enum class RawByteOrder {
    LITTLE_ENDIAN,
    BIG_ENDIAN,
}

@Serializable
data class IntSize(
    val width: Int,
    val height: Int,
)

@Serializable
data class IntRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

@Serializable
data class Matrix3Values(
    val values: List<Double>,
) {
    init {
        require(values.size == 9) { "A 3x3 matrix requires exactly 9 values" }
    }
}

@Serializable
data class RggbGains(
    val red: Float,
    val greenEven: Float,
    val greenOdd: Float,
    val blue: Float,
)

@Serializable
data class LensShadingMapData(
    val width: Int,
    val height: Int,
    val gainsRggb: List<Float>,
) {
    init {
        require(width > 0 && height > 0)
        require(gainsRggb.size == width * height * 4)
        require(gainsRggb.all { it.isFinite() && it > 0f }) {
            "Lens-shading gains must be finite and positive"
        }
    }
}

data class RawPlane(
    val bytes: ByteArray,
    val size: IntSize,
    val crop: IntRect = IntRect(0, 0, size.width, size.height),
    val rowStride: Int,
    val pixelStride: Int,
    val byteOrder: RawByteOrder,
    val timestampNs: Long,
    val sha256: String,
    val provenance: SourceProvenance = SourceProvenance.OFFICIAL_RAW_SENSOR,
)

@Serializable
enum class YuvColorMatrix {
    BT601,
    BT709,
    BT2020,
}

@Serializable
enum class YuvRange {
    FULL,
    LIMITED,
    UNKNOWN,
}

@Serializable
data class AppliedCaptureControls(
    val supported: List<String>,
    val requested: Map<String, String>,
    val reported: Map<String, String?>,
)

data class YuvPlane(
    val bytes: ByteArray,
    val rowStride: Int,
    val pixelStride: Int,
)

data class YuvFrame(
    val size: IntSize,
    val crop: IntRect = IntRect(0, 0, size.width, size.height),
    val y: YuvPlane,
    val u: YuvPlane,
    val v: YuvPlane,
    val timestampNs: Long,
    val sha256: String,
    val colorMatrix: YuvColorMatrix,
    val range: YuvRange,
    val provenance: SourceProvenance = SourceProvenance.DEGRADED_YUV_OEM,
)

@Serializable
data class YuvMetadata(
    val cameraId: String,
    val physicalCameraId: String? = null,
    val captureMode: CaptureMode = CaptureMode.DEGRADED_YUV,
    val sensorTimestampNs: Long,
    val frameNumber: Long,
    val sensorOrientationDegrees: Int,
    val deviceRotationDegrees: Int,
    val dataSpace: Int,
    val colorMatrix: YuvColorMatrix,
    val range: YuvRange,
    val iso: Int? = null,
    val exposureTimeNs: Long? = null,
    val focalLengthMm: Float? = null,
    val lensFacing: LensFacing = LensFacing.BACK,
    val previewMirrored: Boolean = false,
    val outputMirrored: Boolean = false,
    val flashModeRequested: UserFlashMode = UserFlashMode.OFF,
    val flashSource: FlashSource = FlashSource.NONE,
    val flashStateReported: String? = null,
    val flashFired: Boolean? = null,
    val strengthRequested: Int? = null,
    val strengthReported: Int? = null,
    val resolvedFlashMode: ResolvedFlashMode = ResolvedFlashMode.OFF,
    val aeModeApplied: Int? = null,
    val precaptureTriggerFrameNumber: Long? = null,
    val precaptureTriggerTimestampNs: Long? = null,
    val convergedFrameNumber: Long? = null,
    val convergedTimestampNs: Long? = null,
    val aeStateSequence: List<Int?> = emptyList(),
    val awbStateSequence: List<Int?> = emptyList(),
    val appliedControls: AppliedCaptureControls? = null,
    val provenance: SourceProvenance = SourceProvenance.DEGRADED_YUV_OEM,
) {
    init {
        require(captureMode == CaptureMode.DEGRADED_YUV)
        require(provenance == SourceProvenance.DEGRADED_YUV_OEM)
    }
}

@Serializable
data class RawMetadata(
    val cameraId: String,
    val physicalCameraId: String? = null,
    val captureMode: CaptureMode,
    val sensorTimestampNs: Long,
    val frameNumber: Long,
    val cfa: ColorFilterArrangement,
    val blackLevelsRggb: List<Float>,
    val whiteLevel: Int,
    val usedDynamicBlackLevel: Boolean,
    val usedDynamicWhiteLevel: Boolean,
    val colorCorrectionGains: RggbGains? = null,
    val colorCorrectionTransform: Matrix3Values? = null,
    val neutralColorPointRgb: List<Double>? = null,
    val referenceIlluminant1: Int? = null,
    val referenceIlluminant2: Int? = null,
    val calibrationTransform1: Matrix3Values? = null,
    val calibrationTransform2: Matrix3Values? = null,
    val colorTransform1: Matrix3Values? = null,
    val colorTransform2: Matrix3Values? = null,
    val forwardMatrix1: Matrix3Values? = null,
    val forwardMatrix2: Matrix3Values? = null,
    val lensShadingMap: LensShadingMapData? = null,
    val pixelArraySize: IntSize? = null,
    val preCorrectionActiveArray: IntRect? = null,
    val rawImageSensorRect: IntRect? = null,
    val sensorOrientationDegrees: Int,
    val deviceRotationDegrees: Int,
    val iso: Int? = null,
    val exposureTimeNs: Long? = null,
    val focalLengthMm: Float? = null,
    val lensFacing: LensFacing = LensFacing.BACK,
    val previewMirrored: Boolean = false,
    val outputMirrored: Boolean = false,
    val flashModeRequested: UserFlashMode = UserFlashMode.OFF,
    val flashSource: FlashSource = FlashSource.NONE,
    val flashStateReported: String? = null,
    val flashFired: Boolean? = null,
    val strengthRequested: Int? = null,
    val strengthReported: Int? = null,
    val resolvedFlashMode: ResolvedFlashMode = ResolvedFlashMode.OFF,
    val aeModeApplied: Int? = null,
    val precaptureTriggerFrameNumber: Long? = null,
    val precaptureTriggerTimestampNs: Long? = null,
    val convergedFrameNumber: Long? = null,
    val convergedTimestampNs: Long? = null,
    val aeStateSequence: List<Int?> = emptyList(),
    val awbStateSequence: List<Int?> = emptyList(),
    val provenance: SourceProvenance = SourceProvenance.OFFICIAL_RAW_SENSOR,
) {
    init {
        require(blackLevelsRggb.size == 4)
        require(blackLevelsRggb.all { it.isFinite() && it >= 0f })
        require(whiteLevel > blackLevelsRggb.max())
        require(
            neutralColorPointRgb == null ||
                neutralColorPointRgb.size == 3 &&
                neutralColorPointRgb.all { it.isFinite() && it > 0.0 },
        )
        require(provenance != SourceProvenance.DEGRADED_YUV_OEM) {
            "RAW metadata cannot carry YUV/OEM provenance"
        }
        require(captureMode != CaptureMode.DEGRADED_YUV) {
            "RAW metadata cannot use degraded YUV capture mode"
        }
        require(
            captureMode != CaptureMode.OFFICIAL_RAW ||
                provenance.isDirectRaw,
        ) { "Official RAW mode requires a public direct RAW provenance" }
        require(
            listOf(pixelArraySize, preCorrectionActiveArray, rawImageSensorRect).all { it == null } ||
                listOf(pixelArraySize, preCorrectionActiveArray, rawImageSensorRect).all { it != null },
        ) { "RAW sensor geometry must be complete or absent" }
    }
}

@Serializable
data class PipelineConfig(
    val outputMaxMegapixels: Double = 12.0,
    val fixedLinearGain: Double = 1.0,
    val jpegQuality: Int = 95,
    val emitDebugArtifacts: Boolean = false,
)

@Serializable
data class StageTiming(
    val stage: String,
    val durationMs: Double,
)

data class PipelineOutput(
    val rgb8: ByteArray,
    val width: Int,
    val height: Int,
    val debugPgm16: ByteArray?,
    val debugMosaic8: ByteArray?,
    val warnings: List<String>,
    val sourceSha256: String,
    val rgbSha256: String,
    val fixedLinearGain: Double,
    val timings: List<StageTiming>,
    val provenance: SourceProvenance = SourceProvenance.OFFICIAL_RAW_SENSOR,
    val implementation: String = "unspecified",
    val workerBands: Int = 1,
    val gammaStrategy: String = "pow",
    val allocationEstimateBytes: Long = 0,
    val fullFrameBuffersAllocated: Int = 1,
    val demosaicPixelCount: Long = 0,
)

@Serializable
data class CaptureEvidence(
    val captureId: String,
    val captureMode: CaptureMode,
    val rawSha256: String,
    val rgbSha256: String?,
    val jpegSha256: String?,
    val dngUri: String?,
    val jpegUri: String?,
    val diagnosticsUri: String?,
    val sensorTimestampNs: Long,
    val resultTimestampNs: Long,
    val frameNumber: Long,
    val warnings: List<String>,
    val timings: List<StageTiming>,
    val sourceProvenance: SourceProvenance = when (captureMode) {
        CaptureMode.OFFICIAL_RAW -> SourceProvenance.OFFICIAL_RAW_SENSOR
        CaptureMode.EXPERIMENTAL_RAW -> SourceProvenance.EXPERIMENTAL_VENDOR_RAW
        CaptureMode.DEGRADED_YUV -> SourceProvenance.DEGRADED_YUV_OEM
    },
)
