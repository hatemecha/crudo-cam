package com.crudocam.camera

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureResult
import com.crudocam.core.ResolvedFlashMode
import com.crudocam.core.ResolvedFlashPolicy

internal data class PrecaptureRequestTag(
    val captureId: String,
    val generation: Long,
)

internal data class PrecaptureTriggerResult(
    val frameNumber: Long,
    val sensorTimestampNs: Long?,
    val aeMode: Int?,
    val aeState: Int?,
    val awbState: Int?,
)

internal data class PrecaptureTrace(
    val aeModeApplied: Int? = null,
    val triggerFrameNumber: Long? = null,
    val triggerTimestampNs: Long? = null,
    val convergedFrameNumber: Long? = null,
    val convergedTimestampNs: Long? = null,
    val aeStateSequence: List<Int?> = emptyList(),
    val awbStateSequence: List<Int?> = emptyList(),
)

internal object PrecaptureConvergencePolicy {
    fun accepts(
        aeState: Int?,
        awbState: Int?,
        afState: Int?,
        postBoundaryFrameCount: Int,
    ): Boolean {
        val afReady = afState == null ||
            afState == CameraMetadata.CONTROL_AF_STATE_INACTIVE ||
            afState == CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
            afState == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED ||
            afState == CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
        val aeReady = aeState == CameraMetadata.CONTROL_AE_STATE_CONVERGED ||
            aeState == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED ||
            aeState == CameraMetadata.CONTROL_AE_STATE_LOCKED
        val awbReady = awbState == CameraMetadata.CONTROL_AWB_STATE_CONVERGED ||
            awbState == CameraMetadata.CONTROL_AWB_STATE_LOCKED
        val aeReadyOrLimited = aeReady ||
            aeState == null && postBoundaryFrameCount >= NULL_STATE_FRAME_LIMIT
        val awbReadyOrLimited = awbReady ||
            awbState == null && postBoundaryFrameCount >= NULL_STATE_FRAME_LIMIT
        return afReady && aeReadyOrLimited && awbReadyOrLimited
    }

    private const val NULL_STATE_FRAME_LIMIT = 3
}

internal fun ResolvedFlashPolicy.aeMode(): Int = when (mode) {
    ResolvedFlashMode.HARDWARE_AUTO_AE -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
    ResolvedFlashMode.HARDWARE_ALWAYS_AE -> CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
    ResolvedFlashMode.SCREEN_EXTERNAL_AE -> CameraMetadata.CONTROL_AE_MODE_ON_EXTERNAL_FLASH
    else -> CameraMetadata.CONTROL_AE_MODE_ON
}

internal fun flashStateName(value: Int?): String? = when (value) {
    null -> null
    CameraMetadata.FLASH_STATE_UNAVAILABLE -> "UNAVAILABLE"
    CameraMetadata.FLASH_STATE_CHARGING -> "CHARGING"
    CameraMetadata.FLASH_STATE_READY -> "READY"
    CameraMetadata.FLASH_STATE_FIRED -> "FIRED"
    CameraMetadata.FLASH_STATE_PARTIAL -> "PARTIAL"
    else -> "UNKNOWN_$value"
}

internal fun flashFired(result: CaptureResult): Boolean? =
    result[CaptureResult.FLASH_STATE]?.let {
        it == CameraMetadata.FLASH_STATE_FIRED || it == CameraMetadata.FLASH_STATE_PARTIAL
    }
