package com.crudocam.camera

import android.app.ActivityManager
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import com.crudocam.core.CameraEndpoint
import com.crudocam.core.CaptureMode
import com.crudocam.core.IntSize
import com.crudocam.core.SourceProvenance

data class CameraStreamPlan(
    val logicalCameraId: String,
    val physicalCameraId: String?,
    val previewSize: IntSize,
    val rawCandidates: List<RawStreamSelection>,
)

data class RawStreamSelection(
    val memory: MemorySafeRawSelection,
    val imageFormat: Int,
    val provenance: SourceProvenance,
)

class CameraStreamPlanner(
    context: Context,
) {
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val memoryClassMb = context.getSystemService(ActivityManager::class.java).memoryClass

    fun plan(
        endpoint: CameraEndpoint,
        viewSize: IntSize,
        outputMaxMegapixels: Double = 12.0,
        emitDebugArtifacts: Boolean = false,
    ): CameraStreamPlan {
        require(endpoint.captureMode != CaptureMode.DEGRADED_YUV) {
            "RawCameraController cannot open a degraded YUV endpoint"
        }
        require(
            endpoint.captureMode != CaptureMode.EXPERIMENTAL_RAW ||
                ExperimentalRawPolicy.allowed,
        ) {
            "Unannounced RAW probing is excluded from production variants"
        }
        val logical = cameraManager.getCameraCharacteristics(endpoint.logicalCameraId)
        val physical = endpoint.physicalCameraId?.let(cameraManager::getCameraCharacteristics)
        val streamOwner = physical ?: logical
        val streamMap = streamOwner[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
        val formats = listOf(
            ImageFormat.RAW_SENSOR to SourceProvenance.OFFICIAL_RAW_SENSOR,
            ImageFormat.RAW10 to SourceProvenance.PACKED_RAW10,
            ImageFormat.RAW12 to SourceProvenance.PACKED_RAW12,
            ImageFormat.RAW14 to SourceProvenance.PACKED_RAW14,
        )

        val previewSizes = logical[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
            ?.getOutputSizes(SurfaceTexture::class.java)
            ?.map { IntSize(it.width, it.height) }
            .orEmpty()
        val candidates = formats.flatMap { (format, provenance) ->
            val sizes = runCatching { streamMap?.getOutputSizes(format) }
                .getOrNull()
                ?.map { IntSize(it.width, it.height) }
                .orEmpty()
                .sortedByDescending { it.width.toLong() * it.height }
            sizes.mapNotNull { size ->
                MemoryBudgetSelector.select(
                    candidates = listOf(size),
                    memoryClassMb = memoryClassMb,
                    outputMaxMegapixels = outputMaxMegapixels,
                    emitDebugArtifacts = emitDebugArtifacts,
                )?.let { RawStreamSelection(it, format, provenance) }
            }
        }
        require(candidates.isNotEmpty()) {
            "No RAW resolution fits within 45% of the ${memoryClassMb} MiB memory class"
        }

        return CameraStreamPlan(
            logicalCameraId = endpoint.logicalCameraId,
            physicalCameraId = endpoint.physicalCameraId,
            previewSize = PreviewSizeSelector.select(previewSizes, viewSize),
            rawCandidates = candidates,
        )
    }
}
