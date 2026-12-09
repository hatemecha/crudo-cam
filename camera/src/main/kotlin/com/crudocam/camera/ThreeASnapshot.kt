package com.crudocam.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult

/**
 * Freezes the measured single-frame sensor/post-processing decision only when the HAL advertises
 * the complete manual capabilities and every required result value exists.
 */
internal fun CaptureRequest.Builder.applyThreeASnapshotIfSupported(
    characteristics: CameraCharacteristics,
    result: TotalCaptureResult?,
) {
    result ?: return
    val capabilities = characteristics[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]
        ?.toSet()
        .orEmpty()
    val keys = characteristics.availableCaptureRequestKeys
    val exposure = result[CaptureResult.SENSOR_EXPOSURE_TIME]
    val sensitivity = result[CaptureResult.SENSOR_SENSITIVITY]
    if (
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capabilities &&
        exposure != null &&
        sensitivity != null &&
        CaptureRequest.CONTROL_AE_MODE in keys &&
        CaptureRequest.SENSOR_EXPOSURE_TIME in keys &&
        CaptureRequest.SENSOR_SENSITIVITY in keys
    ) {
        set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
        set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
        set(CaptureRequest.SENSOR_SENSITIVITY, sensitivity)
        result[CaptureResult.SENSOR_FRAME_DURATION]?.let { duration ->
            if (CaptureRequest.SENSOR_FRAME_DURATION in keys) {
                set(CaptureRequest.SENSOR_FRAME_DURATION, duration)
            }
        }
    }

    val focusDistance = result[CaptureResult.LENS_FOCUS_DISTANCE]
    if (
        focusDistance != null &&
        CaptureRequest.CONTROL_AF_MODE in keys &&
        CaptureRequest.LENS_FOCUS_DISTANCE in keys
    ) {
        set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
        set(CaptureRequest.LENS_FOCUS_DISTANCE, focusDistance)
    }

    val gains = result[CaptureResult.COLOR_CORRECTION_GAINS]
    val transform = result[CaptureResult.COLOR_CORRECTION_TRANSFORM]
    if (
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in capabilities &&
        gains != null &&
        transform != null &&
        CaptureRequest.CONTROL_AWB_MODE in keys &&
        CaptureRequest.COLOR_CORRECTION_MODE in keys &&
        CaptureRequest.COLOR_CORRECTION_GAINS in keys &&
        CaptureRequest.COLOR_CORRECTION_TRANSFORM in keys
    ) {
        set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
        set(
            CaptureRequest.COLOR_CORRECTION_MODE,
            CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX,
        )
        set(CaptureRequest.COLOR_CORRECTION_GAINS, gains)
        set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, transform)
    }
}
