package com.crudocam.app

import com.crudocam.core.CameraEndpoint
import com.crudocam.core.LensFacing
import com.crudocam.core.UserFlashMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class CaptureRequestItem(
    val captureId: String,
    val requestedAtEpochMs: Long,
    val deviceRotationDegrees: Int,
    val previewReferencePath: String?,
    val endpoint: CameraEndpoint,
    val lensFacing: LensFacing,
    val flashMode: UserFlashMode,
    val outputMirrored: Boolean,
    val outputMaxMegapixels: Double,
    val jpegQuality: Int,
    val queueSequence: Long,
)

enum class CaptureJobStatus {
    QUEUED,
    ACQUIRING,
    PROCESSING,
    SAVING,
    COMPLETED,
    CANCELLED,
    FAILED,
}

data class CaptureJobUi(
    val captureId: String,
    val requestedAtEpochMs: Long,
    val status: CaptureJobStatus,
    val error: String? = null,
)

class CaptureJobTracker(
    private val maxActiveJobs: Int,
    private val maxRecentJobs: Int = 12,
) {
    private val jobs = mutableListOf<CaptureJobUi>()

    init {
        require(maxActiveJobs > 0)
        require(maxRecentJobs >= maxActiveJobs)
    }

    @Synchronized
    fun enqueue(request: CaptureRequestItem): Boolean {
        if (activeCount >= maxActiveJobs) return false
        jobs += CaptureJobUi(
            captureId = request.captureId,
            requestedAtEpochMs = request.requestedAtEpochMs,
            status = CaptureJobStatus.QUEUED,
        )
        trim()
        return true
    }

    @Synchronized
    fun transition(captureId: String, status: CaptureJobStatus) {
        update(captureId) {
            require(status in allowedTransitions(it.status)) {
                "Invalid capture job transition ${it.status} -> $status"
            }
            it.copy(status = status, error = null)
        }
    }

    @Synchronized
    fun fail(captureId: String, error: String) {
        update(captureId) {
            require(it.status.isActive) { "Cannot fail terminal job ${it.status}" }
            it.copy(status = CaptureJobStatus.FAILED, error = error)
        }
    }

    @Synchronized
    fun cancel(captureId: String, reason: String) {
        update(captureId) {
            require(it.status.isActive) { "Cannot cancel terminal job ${it.status}" }
            it.copy(status = CaptureJobStatus.CANCELLED, error = reason)
        }
    }

    @get:Synchronized
    val activeCount: Int
        get() = jobs.count { it.status.isActive }

    @get:Synchronized
    val acquiringCount: Int
        get() = jobs.count { it.status == CaptureJobStatus.ACQUIRING }

    @get:Synchronized
    val blocksCameraSwitch: Boolean
        get() = jobs.any {
            it.status == CaptureJobStatus.QUEUED || it.status == CaptureJobStatus.ACQUIRING
        }

    @get:Synchronized
    val processingCount: Int
        get() = jobs.count {
            it.status == CaptureJobStatus.PROCESSING || it.status == CaptureJobStatus.SAVING
        }

    @Synchronized
    fun snapshot(): List<CaptureJobUi> = jobs.toList()

    private fun update(captureId: String, transform: (CaptureJobUi) -> CaptureJobUi) {
        val index = jobs.indexOfFirst { it.captureId == captureId }
        if (index >= 0) jobs[index] = transform(jobs[index])
        trim()
    }

    private fun trim() {
        while (jobs.size > maxRecentJobs) {
            val terminal = jobs.indexOfFirst { !it.status.isActive }
            if (terminal < 0) return
            jobs.removeAt(terminal)
        }
    }

    private fun allowedTransitions(status: CaptureJobStatus): Set<CaptureJobStatus> = when (status) {
        CaptureJobStatus.QUEUED -> setOf(CaptureJobStatus.ACQUIRING)
        CaptureJobStatus.ACQUIRING -> setOf(CaptureJobStatus.PROCESSING)
        CaptureJobStatus.PROCESSING -> setOf(CaptureJobStatus.SAVING)
        CaptureJobStatus.SAVING -> setOf(CaptureJobStatus.COMPLETED)
        CaptureJobStatus.COMPLETED,
        CaptureJobStatus.CANCELLED,
        CaptureJobStatus.FAILED,
        -> emptySet()
    }
}

val CaptureJobStatus.isActive: Boolean
    get() = this != CaptureJobStatus.COMPLETED &&
        this != CaptureJobStatus.CANCELLED &&
        this != CaptureJobStatus.FAILED

object CaptureIdGenerator {
    private val sequence = AtomicLong()

    fun next(nowEpochMs: Long = System.currentTimeMillis()): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(nowEpochMs))
        return "${timestamp}_${sequence.getAndIncrement().toString().padStart(6, '0')}"
    }
}
