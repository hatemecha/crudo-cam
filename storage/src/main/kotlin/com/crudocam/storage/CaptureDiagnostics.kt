package com.crudocam.storage

import com.crudocam.core.CaptureEvidence
import com.crudocam.core.RawMetadata
import com.crudocam.core.StageTiming
import com.crudocam.core.YuvMetadata
import kotlinx.serialization.Serializable

@Serializable
data class CaptureDiagnostics(
    val schemaVersion: Int = 4,
    val captureId: String,
    val manufacturer: String,
    val model: String,
    val buildFingerprint: String,
    val cameraVersion: String?,
    val requestedAspectRatio: String,
    val rawWidth: Int,
    val rawHeight: Int,
    val rawRowStride: Int,
    val rawPixelStride: Int,
    val rawByteOrder: String,
    val metadata: RawMetadata,
    val evidence: CaptureEvidence,
    val memoryClassMb: Int,
    val heapBeforeCaptureBytes: Long,
    val heapAfterPayloadCopyBytes: Long,
    val heapPeakUsedBytes: Long,
    val heapMaximumBytes: Long,
    val pipelineImplementation: String,
    val workerBands: Int,
    val gammaStrategy: String,
    val pipelineAllocationEstimateBytes: Long,
    val fullFrameBuffersAllocated: Int,
    val demosaicPixelCount: Long,
)

@Serializable
data class CaptureFailureDiagnostics(
    val schemaVersion: Int = 1,
    val captureId: String,
    val stage: String,
    val errorType: String,
    val message: String,
    val rawSha256: String?,
    val metadata: RawMetadata?,
)

@Serializable
data class YuvCaptureDiagnostics(
    val schemaVersion: Int = 4,
    val captureId: String,
    val manufacturer: String,
    val model: String,
    val buildFingerprint: String,
    val cameraVersion: String?,
    val requestedAspectRatio: String,
    val width: Int,
    val height: Int,
    val cropLeft: Int,
    val cropTop: Int,
    val cropRight: Int,
    val cropBottom: Int,
    val yRowStride: Int,
    val yPixelStride: Int,
    val uRowStride: Int,
    val uPixelStride: Int,
    val vRowStride: Int,
    val vPixelStride: Int,
    val metadata: YuvMetadata,
    val sourceSha256: String,
    val rgbSha256: String,
    val jpegSha256: String,
    val jpegUri: String,
    val warnings: List<String>,
    val timings: List<StageTiming>,
    val memoryClassMb: Int,
    val heapBeforeCaptureBytes: Long,
    val heapAfterPayloadCopyBytes: Long,
    val heapPeakUsedBytes: Long,
    val heapMaximumBytes: Long,
    val pipelineImplementation: String,
    val workerBands: Int,
    val pipelineAllocationEstimateBytes: Long,
    val fullFrameBuffersAllocated: Int,
)

@Serializable
data class YuvCaptureFailureDiagnostics(
    val schemaVersion: Int = 1,
    val captureId: String,
    val stage: String,
    val errorType: String,
    val message: String,
    val sourceSha256: String?,
    val metadata: YuvMetadata?,
)
