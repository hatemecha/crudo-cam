package com.crudocam.camera

import android.Manifest
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.os.Build
import androidx.annotation.RequiresPermission
import com.crudocam.core.CameraCapability
import com.crudocam.core.CapabilityReport
import com.crudocam.core.CaptureMode
import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.FlashCapability
import com.crudocam.core.LensFacing

class CameraCapabilityProbe(
    context: Context,
) {
    private val cameraManager = context.getSystemService(CameraManager::class.java)

    // Source: https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics
    @RequiresPermission(Manifest.permission.CAMERA)
    fun createReport(): CapabilityReport {
        val visibleIds = cameraManager.cameraIdList.toList()
        val visibleCharacteristics = visibleIds.associateWith(cameraManager::getCameraCharacteristics)
        val parents = buildMap<String, MutableList<String>> {
            visibleCharacteristics.forEach { (logicalId, characteristics) ->
                characteristics.physicalCameraIds.forEach { physicalId ->
                    getOrPut(physicalId) { mutableListOf() } += logicalId
                }
            }
        }
        val allIds = (visibleIds + parents.keys).distinct()
        val cameras = allIds.map { cameraId ->
            val characteristics = visibleCharacteristics[cameraId]
                ?: cameraManager.getCameraCharacteristics(cameraId)
            inspect(cameraId, parents[cameraId].orEmpty(), characteristics)
        }
        return CapabilityReport(
            generatedAtEpochMs = System.currentTimeMillis(),
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            buildFingerprint = Build.FINGERPRINT,
            sdkInt = Build.VERSION.SDK_INT,
            cameras = cameras,
            backEndpoint = EndpointSelector.select(
                cameras,
                LensFacing.BACK,
                allowExperimentalRaw = ExperimentalRawPolicy.allowed,
            ),
            frontEndpoint = EndpointSelector.select(
                cameras,
                LensFacing.FRONT,
                allowExperimentalRaw = ExperimentalRawPolicy.allowed,
            ),
        )
    }

    private fun inspect(
        cameraId: String,
        parentLogicalIds: List<String>,
        characteristics: CameraCharacteristics,
    ): CameraCapability {
        val capabilities = characteristics[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]
            ?.toList()
            .orEmpty()
            .map(::capabilityName)
            .sorted()
        val streamMap = characteristics[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
        val rawStreams = buildList {
            addAll(streamMap?.streams(ImageFormat.RAW_SENSOR).orEmpty())
            addAll(streamMap?.streams(ImageFormat.RAW10).orEmpty())
            addAll(streamMap?.streams(ImageFormat.RAW12).orEmpty())
            addAll(streamMap?.streams(ImageFormat.RAW14).orEmpty())
            addAll(streamMap?.streams(ImageFormat.RAW_PRIVATE).orEmpty())
        }
        val yuvStreams = streamMap?.streams(ImageFormat.YUV_420_888).orEmpty()
        val cfa = cfaName(characteristics[CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT])
        val calibration1 = characteristics[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1].toValues()
        val calibration2 = characteristics[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2].toValues()
        val color1 = characteristics[CameraCharacteristics.SENSOR_COLOR_TRANSFORM1].toValues()
        val color2 = characteristics[CameraCharacteristics.SENSOR_COLOR_TRANSFORM2].toValues()
        val forward1 = characteristics[CameraCharacteristics.SENSOR_FORWARD_MATRIX1].toValues()
        val forward2 = characteristics[CameraCharacteristics.SENSOR_FORWARD_MATRIX2].toValues()
        val matrices = linkedMapOf(
            "calibrationTransform1" to calibration1,
            "calibrationTransform2" to calibration2,
            "colorTransform1" to color1,
            "colorTransform2" to color2,
            "forwardMatrix1" to forward1,
            "forwardMatrix2" to forward2,
        )
        val matrixValidation = validateMatrices(matrices)
        val requiredMatrixValidation = validateMatrices(
            matrices.filterKeys { it.endsWith("1") },
        )
        val blackLevels = characteristics[CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN].toRggb(cfa)
        val whiteLevel = characteristics[CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL]
        val illuminant1 = characteristics[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1]
        val hasValidRequiredMatrices = requiredMatrixValidation.none {
            it.endsWith(":missing") ||
                it.endsWith(":singular") ||
                it.endsWith(":non_finite")
        }
        // Calibration transforms are legitimately identity on many calibrated cameras.
        // Treat the matrices as placeholders only when both transforms carrying color
        // information are identity.
        val hasPlaceholderMatrices =
            requiredMatrixValidation.any { it == "colorTransform1:identity" } &&
                requiredMatrixValidation.any { it == "forwardMatrix1:identity" }
        val supportsV1Cfa = cfa in setOf(
            ColorFilterArrangement.RGGB,
            ColorFilterArrangement.GRBG,
            ColorFilterArrangement.GBRG,
            ColorFilterArrangement.BGGR,
        )
        val hasCriticalMetadata = supportsV1Cfa &&
            blackLevels != null &&
            whiteLevel != null &&
            illuminant1 != null &&
            hasValidRequiredMatrices
        val announcesRaw = "RAW" in capabilities
        val decodableRawStreams = rawStreams.filter { it.format != "RAW_PRIVATE" }
        val classification = when {
            announcesRaw && decodableRawStreams.isNotEmpty() && hasCriticalMetadata -> CaptureMode.OFFICIAL_RAW
            !announcesRaw &&
                decodableRawStreams.isNotEmpty() &&
                hasCriticalMetadata &&
                !hasPlaceholderMatrices -> CaptureMode.EXPERIMENTAL_RAW
            else -> CaptureMode.DEGRADED_YUV
        }
        val reason = when (classification) {
            CaptureMode.OFFICIAL_RAW -> "RAW capability, a public decodable RAW stream and required metadata are available."
            CaptureMode.EXPERIMENTAL_RAW -> "A public packed/RAW_SENSOR stream is exposed without the RAW capability; explicit dev validation is required."
            CaptureMode.DEGRADED_YUV -> buildString {
                append("RAW V1 unavailable:")
                if (!announcesRaw) append(" capability missing;")
                if (decodableRawStreams.isEmpty()) append(" decodable public RAW stream missing;")
                if (!supportsV1Cfa) append(" unsupported CFA $cfa;")
                if (!hasCriticalMetadata) append(" critical DNG metadata incomplete;")
                if (!announcesRaw && hasPlaceholderMatrices) append(" placeholder color matrices;")
            }
        }
        val physicalSize = characteristics[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE]
        val requestKeys = characteristics.availableCaptureRequestKeys
        val resultKeys = characteristics.availableCaptureResultKeys
        val aeModes = characteristics[CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES]
            ?.toSet()
            .orEmpty()
        val flashAvailable = characteristics[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true
        val flashCapability = FlashCapability(
            hardwareAvailable = flashAvailable,
            autoAeSupported = flashAvailable &&
                CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH in aeModes,
            alwaysAeSupported = flashAvailable &&
                CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH in aeModes,
            externalAeSupported = CameraMetadata.CONTROL_AE_MODE_ON_EXTERNAL_FLASH in aeModes,
            flashModeSupported = CaptureRequest.FLASH_MODE in requestKeys,
            aePrecaptureTriggerSupported =
                CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER in requestKeys,
            flashStateReported = CaptureResult.FLASH_STATE in resultKeys,
            singleStrengthMax = if (Build.VERSION.SDK_INT >= 35) {
                characteristics[CameraCharacteristics.FLASH_SINGLE_STRENGTH_MAX_LEVEL]
            } else null,
            singleStrengthDefault = if (Build.VERSION.SDK_INT >= 35) {
                characteristics[CameraCharacteristics.FLASH_SINGLE_STRENGTH_DEFAULT_LEVEL]
            } else null,
            torchStrengthMax = if (Build.VERSION.SDK_INT >= 35) {
                characteristics[CameraCharacteristics.FLASH_TORCH_STRENGTH_MAX_LEVEL]
            } else null,
            torchStrengthDefault = if (Build.VERSION.SDK_INT >= 35) {
                characteristics[CameraCharacteristics.FLASH_TORCH_STRENGTH_DEFAULT_LEVEL]
            } else null,
            availableAeModes = aeModes.map(::aeModeName).sorted(),
        )

        return CameraCapability(
            cameraId = cameraId,
            parentLogicalCameraIds = parentLogicalIds.sorted(),
            physicalCameraIds = characteristics.physicalCameraIds.sorted(),
            lensFacing = lensFacingName(characteristics[CameraCharacteristics.LENS_FACING]),
            hardwareLevel = hardwareLevelName(characteristics[CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL]),
            cameraVersion = characteristics[CameraCharacteristics.INFO_VERSION],
            capabilities = capabilities,
            availableRequestKeys = characteristics.availableCaptureRequestKeys.map { it.name }.sorted(),
            availableResultKeys = characteristics.availableCaptureResultKeys.map { it.name }.sorted(),
            availableCharacteristicKeys = characteristics.keys.map { it.name }.sorted(),
            rawStreams = rawStreams,
            yuvStreams = yuvStreams,
            focalLengthsMm = characteristics[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]
                ?.toList()
                .orEmpty(),
            sensorPhysicalWidthMm = physicalSize?.width,
            sensorPhysicalHeightMm = physicalSize?.height,
            cfa = cfa,
            blackLevelsRggb = blackLevels,
            whiteLevel = whiteLevel,
            referenceIlluminant1 = illuminant1,
            referenceIlluminant2 = characteristics[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2]?.toInt(),
            calibrationTransform1 = calibration1,
            calibrationTransform2 = calibration2,
            colorTransform1 = color1,
            colorTransform2 = color2,
            forwardMatrix1 = forward1,
            forwardMatrix2 = forward2,
            matrixDeterminants = matrices.mapValues { (_, matrix) ->
                matrix?.let { determinant(it.values) }
            },
            matrixValidation = matrixValidation,
            classification = classification,
            classificationReason = reason,
            flashCapability = flashCapability,
        )
    }

    private fun aeModeName(mode: Int): String = when (mode) {
        CameraMetadata.CONTROL_AE_MODE_OFF -> "OFF"
        CameraMetadata.CONTROL_AE_MODE_ON -> "ON"
        CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH -> "ON_AUTO_FLASH"
        CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH -> "ON_ALWAYS_FLASH"
        CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH_REDEYE -> "ON_AUTO_FLASH_REDEYE"
        CameraMetadata.CONTROL_AE_MODE_ON_EXTERNAL_FLASH -> "ON_EXTERNAL_FLASH"
        else -> "UNKNOWN_$mode"
    }
}
