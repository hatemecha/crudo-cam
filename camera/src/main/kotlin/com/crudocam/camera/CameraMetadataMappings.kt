package com.crudocam.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.BlackLevelPattern
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.StreamConfigurationMap
import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.LensFacing
import com.crudocam.core.Matrix3Values
import com.crudocam.core.StreamCapability
import kotlin.math.abs

internal fun hardwareLevelName(level: Int?): String = when (level) {
    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
    else -> "UNKNOWN"
}

internal fun lensFacingName(facing: Int?): LensFacing = when (facing) {
    CameraCharacteristics.LENS_FACING_BACK -> LensFacing.BACK
    CameraCharacteristics.LENS_FACING_FRONT -> LensFacing.FRONT
    CameraCharacteristics.LENS_FACING_EXTERNAL -> LensFacing.EXTERNAL
    else -> LensFacing.UNKNOWN
}

internal fun capabilityName(capability: Int): String = when (capability) {
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE -> "BACKWARD_COMPATIBLE"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR -> "MANUAL_SENSOR"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING -> "MANUAL_POST_PROCESSING"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW -> "RAW"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING -> "PRIVATE_REPROCESSING"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS -> "READ_SENSOR_SETTINGS"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE -> "BURST_CAPTURE"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING -> "YUV_REPROCESSING"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT -> "DEPTH_OUTPUT"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO -> "HIGH_SPEED_VIDEO"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MOTION_TRACKING -> "MOTION_TRACKING"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA -> "LOGICAL_MULTI_CAMERA"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME -> "MONOCHROME"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_SECURE_IMAGE_DATA -> "SECURE_IMAGE_DATA"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_SYSTEM_CAMERA -> "SYSTEM_CAMERA"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_OFFLINE_PROCESSING -> "OFFLINE_PROCESSING"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR -> "ULTRA_HIGH_RESOLUTION_SENSOR"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_REMOSAIC_REPROCESSING -> "REMOSAIC_REPROCESSING"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT -> "DYNAMIC_RANGE_TEN_BIT"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_STREAM_USE_CASE -> "STREAM_USE_CASE"
    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_COLOR_SPACE_PROFILES -> "COLOR_SPACE_PROFILES"
    else -> "UNKNOWN_$capability"
}

internal fun cfaName(value: Int?): ColorFilterArrangement = when (value) {
    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> ColorFilterArrangement.RGGB
    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> ColorFilterArrangement.GRBG
    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> ColorFilterArrangement.GBRG
    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> ColorFilterArrangement.BGGR
    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGB -> ColorFilterArrangement.RGB
    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_MONO -> ColorFilterArrangement.MONO
    CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_NIR -> ColorFilterArrangement.NIR
    else -> ColorFilterArrangement.UNKNOWN
}

internal fun ColorSpaceTransform?.toValues(): Matrix3Values? {
    this ?: return null
    return Matrix3Values(
        buildList(9) {
            for (row in 0..2) {
                for (column in 0..2) {
                    add(getElement(column, row).toDouble())
                }
            }
        },
    )
}

internal fun BlackLevelPattern?.toRggb(cfa: ColorFilterArrangement): List<Int>? {
    this ?: return null
    return canonicalizeCfaChannels(
        valuesInCfaOrder = listOf(
            getOffsetForIndex(0, 0),
            getOffsetForIndex(1, 0),
            getOffsetForIndex(0, 1),
            getOffsetForIndex(1, 1),
        ),
        cfa = cfa,
    )
}

internal fun <T> canonicalizeCfaChannels(
    valuesInCfaOrder: List<T>,
    cfa: ColorFilterArrangement,
): List<T>? {
    if (valuesInCfaOrder.size != 4) return null
    val canonical = MutableList<T?>(4) { null }
    for (index in 0..3) {
        val channel = channelAt(cfa, index and 1, index shr 1) ?: return null
        canonical[channel.canonicalIndex] = valuesInCfaOrder[index]
    }
    @Suppress("UNCHECKED_CAST")
    return canonical.map { it as T }
}

internal fun StreamConfigurationMap.streams(format: Int): List<StreamCapability> {
    val sizes = runCatching { getOutputSizes(format)?.toList().orEmpty() }.getOrDefault(emptyList())
    return sizes
        .sortedByDescending { it.width.toLong() * it.height }
        .map { size ->
            StreamCapability(
                format = when (format) {
                    ImageFormat.RAW_SENSOR -> "RAW_SENSOR"
                    ImageFormat.RAW10 -> "RAW10"
                    ImageFormat.RAW12 -> "RAW12"
                    ImageFormat.RAW14 -> "RAW14"
                    ImageFormat.RAW_PRIVATE -> "RAW_PRIVATE"
                    ImageFormat.YUV_420_888 -> "YUV_420_888"
                    else -> format.toString()
                },
                width = size.width,
                height = size.height,
                minimumFrameDurationNs = runCatching {
                    getOutputMinFrameDuration(format, size).takeIf { it > 0 }
                }.getOrNull(),
                stallDurationNs = runCatching {
                    getOutputStallDuration(format, size).takeIf { it > 0 }
                }.getOrNull(),
            )
        }
}

internal fun validateMatrices(matrices: Map<String, Matrix3Values?>): List<String> {
    val messages = mutableListOf<String>()
    matrices.forEach { (name, matrix) ->
        if (matrix == null) {
            messages += "$name:missing"
        } else {
            val determinant = determinant(matrix.values)
            when {
                !determinant.isFinite() -> messages += "$name:non_finite"
                abs(determinant) <= 1e-10 -> messages += "$name:singular"
                isIdentity(matrix.values) -> messages += "$name:identity"
                else -> messages += "$name:valid"
            }
        }
    }
    return messages
}

private enum class ProbeChannel {
    RED,
    GREEN_EVEN,
    GREEN_ODD,
    BLUE,
    ;

    val canonicalIndex: Int
        get() = when (this) {
            RED -> 0
            GREEN_EVEN -> 1
            GREEN_ODD -> 2
            BLUE -> 3
        }
}

private fun channelAt(cfa: ColorFilterArrangement, x: Int, y: Int): ProbeChannel? {
    val evenX = x == 0
    val evenY = y == 0
    return when (cfa) {
        ColorFilterArrangement.RGGB -> when {
            evenY && evenX -> ProbeChannel.RED
            evenY -> ProbeChannel.GREEN_EVEN
            evenX -> ProbeChannel.GREEN_ODD
            else -> ProbeChannel.BLUE
        }
        ColorFilterArrangement.GRBG -> when {
            evenY && evenX -> ProbeChannel.GREEN_EVEN
            evenY -> ProbeChannel.RED
            evenX -> ProbeChannel.BLUE
            else -> ProbeChannel.GREEN_ODD
        }
        ColorFilterArrangement.GBRG -> when {
            evenY && evenX -> ProbeChannel.GREEN_EVEN
            evenY -> ProbeChannel.BLUE
            evenX -> ProbeChannel.RED
            else -> ProbeChannel.GREEN_ODD
        }
        ColorFilterArrangement.BGGR -> when {
            evenY && evenX -> ProbeChannel.BLUE
            evenY -> ProbeChannel.GREEN_EVEN
            evenX -> ProbeChannel.GREEN_ODD
            else -> ProbeChannel.RED
        }
        else -> null
    }
}

internal fun determinant(m: List<Double>): Double =
    m[0] * (m[4] * m[8] - m[5] * m[7]) -
        m[1] * (m[3] * m[8] - m[5] * m[6]) +
        m[2] * (m[3] * m[7] - m[4] * m[6])

private fun isIdentity(m: List<Double>): Boolean {
    val identity = listOf(
        1.0, 0.0, 0.0,
        0.0, 1.0, 0.0,
        0.0, 0.0, 1.0,
    )
    return m.indices.all { abs(m[it] - identity[it]) < 1e-9 }
}
