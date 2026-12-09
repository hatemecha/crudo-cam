package com.crudocam.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.LensShadingMap
import android.hardware.camera2.params.RggbChannelVector
import android.util.Rational
import com.crudocam.core.CameraEndpoint
import com.crudocam.core.IntRect
import com.crudocam.core.IntSize
import com.crudocam.core.LensShadingMapData
import com.crudocam.core.RawMetadata
import com.crudocam.core.RawPlane
import com.crudocam.core.RggbGains

internal object RawMetadataExtractor {
    fun extract(
        endpoint: CameraEndpoint,
        characteristics: CameraCharacteristics,
        result: CaptureResult,
        totalResult: TotalCaptureResult,
        deviceRotationDegrees: Int,
        rawPlane: RawPlane,
    ): RawMetadata {
        val cfa = cfaName(characteristics[CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT])
        val dynamicBlack = result[CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL]
        val staticBlack = characteristics[CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN].toRggb(cfa)
        val blackLevels = dynamicBlack?.toList()?.let {
            canonicalizeCfaChannels(it, cfa)
                ?: error("Dynamic black level cannot be mapped for CFA $cfa")
        }
            ?: staticBlack?.map(Int::toFloat)
            ?: error("RAW metadata has neither dynamic nor static black level")
        val dynamicWhite = result[CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL]
        val staticWhite = characteristics[CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL]
        val whiteLevel = dynamicWhite ?: staticWhite
            ?: error("RAW metadata has neither dynamic nor static white level")
        val pixelSize = characteristics[CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE]
            ?: error("RAW metadata is missing SENSOR_INFO_PIXEL_ARRAY_SIZE")
        val preCorrection = characteristics[
            CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE
        ] ?: error("RAW metadata is missing SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE")
        val rawSensorRect = when {
            rawPlane.size.width == pixelSize.width &&
                rawPlane.size.height == pixelSize.height ->
                IntRect(0, 0, pixelSize.width, pixelSize.height)
            rawPlane.size.width == preCorrection.width() &&
                rawPlane.size.height == preCorrection.height() ->
                IntRect(
                    preCorrection.left,
                    preCorrection.top,
                    preCorrection.right,
                    preCorrection.bottom,
                )
            else -> error(
                "RAW buffer ${rawPlane.size.width}x${rawPlane.size.height} cannot be mapped " +
                    "unambiguously to pixel array ${pixelSize.width}x${pixelSize.height} or " +
                    "pre-correction active array ${preCorrection.width()}x${preCorrection.height()}",
            )
        }

        return RawMetadata(
            cameraId = endpoint.logicalCameraId,
            physicalCameraId = endpoint.physicalCameraId,
            captureMode = endpoint.captureMode,
            sensorTimestampNs = result[CaptureResult.SENSOR_TIMESTAMP]
                ?: error("CaptureResult is missing SENSOR_TIMESTAMP"),
            frameNumber = totalResult.frameNumber,
            cfa = cfa,
            blackLevelsRggb = blackLevels,
            whiteLevel = whiteLevel,
            usedDynamicBlackLevel = dynamicBlack != null,
            usedDynamicWhiteLevel = dynamicWhite != null,
            colorCorrectionGains = result[CaptureResult.COLOR_CORRECTION_GAINS].toCore(),
            colorCorrectionTransform = result[CaptureResult.COLOR_CORRECTION_TRANSFORM].toValues(),
            neutralColorPointRgb = result[CaptureResult.SENSOR_NEUTRAL_COLOR_POINT].toDoubleList(),
            referenceIlluminant1 = characteristics[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1],
            referenceIlluminant2 = characteristics[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2]
                ?.toInt(),
            calibrationTransform1 = characteristics[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1]
                .toValues(),
            calibrationTransform2 = characteristics[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2]
                .toValues(),
            colorTransform1 = characteristics[CameraCharacteristics.SENSOR_COLOR_TRANSFORM1].toValues(),
            colorTransform2 = characteristics[CameraCharacteristics.SENSOR_COLOR_TRANSFORM2].toValues(),
            forwardMatrix1 = characteristics[CameraCharacteristics.SENSOR_FORWARD_MATRIX1].toValues(),
            forwardMatrix2 = characteristics[CameraCharacteristics.SENSOR_FORWARD_MATRIX2].toValues(),
            lensShadingMap = result[CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP].toCore(),
            pixelArraySize = IntSize(pixelSize.width, pixelSize.height),
            preCorrectionActiveArray = IntRect(
                preCorrection.left,
                preCorrection.top,
                preCorrection.right,
                preCorrection.bottom,
            ),
            rawImageSensorRect = rawSensorRect,
            sensorOrientationDegrees = characteristics[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0,
            deviceRotationDegrees = deviceRotationDegrees,
            iso = result[CaptureResult.SENSOR_SENSITIVITY],
            exposureTimeNs = result[CaptureResult.SENSOR_EXPOSURE_TIME],
            focalLengthMm = result[CaptureResult.LENS_FOCAL_LENGTH],
            provenance = rawPlane.provenance,
        )
    }
}

private fun RggbChannelVector?.toCore(): RggbGains? = this?.let {
    RggbGains(
        red = red,
        greenEven = greenEven,
        greenOdd = greenOdd,
        blue = blue,
    )
}

private fun Array<Rational>?.toDoubleList(): List<Double>? =
    this?.map { it.toDouble() }

private fun LensShadingMap?.toCore(): LensShadingMapData? {
    this ?: return null
    val gains = ArrayList<Float>(columnCount * rowCount * 4)
    for (row in 0 until rowCount) {
        for (column in 0 until columnCount) {
            for (channel in 0..3) {
                gains += getGainFactor(channel, column, row)
            }
        }
    }
    return runCatching {
        LensShadingMapData(
            width = columnCount,
            height = rowCount,
            gainsRggb = gains,
        )
    }.getOrNull()
}
