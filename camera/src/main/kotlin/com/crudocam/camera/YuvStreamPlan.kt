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
import kotlin.math.ceil
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class MemorySafeYuvSelection(
    val size: IntSize,
    val estimatedPeakBytes: Long,
)

data class YuvStreamPlan(
    val logicalCameraId: String,
    val physicalCameraId: String?,
    val previewSize: IntSize,
    val yuvCandidates: List<MemorySafeYuvSelection>,
)

object YuvCaptureSizeSelector {
    fun rank(
        candidates: List<MemorySafeYuvSelection>,
        targetAspectRatio: Double,
    ): List<MemorySafeYuvSelection> {
        require(targetAspectRatio >= 1.0)
        return candidates.sortedWith(
            compareBy<MemorySafeYuvSelection> {
                abs(aspectRatio(it.size) - targetAspectRatio)
            }.thenByDescending {
                it.size.width.toLong() * it.size.height
            },
        )
    }

    private fun aspectRatio(size: IntSize): Double =
        max(size.width, size.height).toDouble() / min(size.width, size.height)
}

class YuvStreamPlanner(
    context: Context,
) {
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val memoryClassMb = context.getSystemService(ActivityManager::class.java).memoryClass

    fun plan(
        endpoint: CameraEndpoint,
        viewSize: IntSize,
        outputMaxMegapixels: Double = 12.0,
        targetAspectRatio: Double? = null,
    ): YuvStreamPlan {
        require(endpoint.captureMode == CaptureMode.DEGRADED_YUV)
        val logical = cameraManager.getCameraCharacteristics(endpoint.logicalCameraId)
        val streamOwner = endpoint.physicalCameraId
            ?.let(cameraManager::getCameraCharacteristics)
            ?: logical
        val yuvSizes = streamOwner[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
            ?.getOutputSizes(ImageFormat.YUV_420_888)
            ?.map { IntSize(it.width, it.height) }
            .orEmpty()
            .filter {
                it.width.toLong() * it.height <= outputMaxMegapixels * 1_000_000.0
            }
            .sortedByDescending { it.width.toLong() * it.height }
        require(yuvSizes.isNotEmpty()) { "Camera ${endpoint.logicalCameraId} exposes no YUV_420_888 output" }
        val budget = (memoryClassMb * MEBIBYTE * 0.45).toLong()
        val candidates = yuvSizes.mapNotNull { size ->
            val pixels = size.width.toLong() * size.height
            val yuvRow = align(size.width.toLong(), 64)
            val chromaRow = align(ceil(size.width / 2.0).toLong(), 64)
            val yuvBytes = yuvRow * size.height + chromaRow * ceil(size.height / 2.0).toLong() * 2
            val estimated = yuvBytes +
                pixels * RGB_BYTES +
                pixels * BITMAP_BYTES +
                (pixels * JPEG_BYTES).toLong() +
                FIXED_MARGIN
            if (estimated <= budget) MemorySafeYuvSelection(size, estimated) else null
        }
        require(candidates.isNotEmpty()) {
            "No YUV resolution fits within 45% of the ${memoryClassMb} MiB memory class"
        }
        val previewSizes = logical[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
            ?.getOutputSizes(SurfaceTexture::class.java)
            ?.map { IntSize(it.width, it.height) }
            .orEmpty()
        val previewSize = PreviewSizeSelector.select(previewSizes, viewSize)
        val requestedRatio = targetAspectRatio
            ?: max(viewSize.width, viewSize.height).toDouble() /
            min(viewSize.width, viewSize.height)
        return YuvStreamPlan(
            logicalCameraId = endpoint.logicalCameraId,
            physicalCameraId = endpoint.physicalCameraId,
            previewSize = previewSize,
            yuvCandidates = YuvCaptureSizeSelector.rank(candidates, requestedRatio),
        )
    }

    private fun align(value: Long, alignment: Long): Long =
        ((value + alignment - 1) / alignment) * alignment

    private companion object {
        const val MEBIBYTE = 1024L * 1024L
        const val RGB_BYTES = 3L
        const val BITMAP_BYTES = 4L
        const val JPEG_BYTES = 1.5
        const val FIXED_MARGIN = 32L * MEBIBYTE
    }
}
