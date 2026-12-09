package com.crudocam.camera

import android.Manifest
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.annotation.RequiresPermission
import com.crudocam.core.CameraEndpoint
import com.crudocam.core.CameraOrientation
import com.crudocam.core.FlashCapturePolicy
import com.crudocam.core.IntRect
import com.crudocam.core.IntSize
import com.crudocam.core.RawByteOrder
import com.crudocam.core.RawPlane
import com.crudocam.core.StageTiming
import com.crudocam.core.SourceProvenance
import com.crudocam.core.UserFlashMode
import java.io.OutputStream
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

data class OpenedRawCamera(
    val previewSize: IntSize,
    val rawSize: IntSize,
    val outputScale: Int,
    val estimatedPeakBytes: Long,
    val preflightAccepted: Boolean,
    val provenance: SourceProvenance,
)

enum class CameraCapturePhase {
    FOCUSING,
    CAPTURING,
}

/**
 * Camera2-only RAW session. The still request targets only RAW_SENSOR; the preview surface never
 * enters the output image path.
 */
class RawCameraController(
    context: Context,
    private val endpoint: CameraEndpoint,
) : AutoCloseable {
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val planner = CameraStreamPlanner(context)
    private val cameraThread = HandlerThread("CrudoCam-Camera2").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val cameraExecutor = Executor { command ->
        if (!cameraHandler.post(command)) command.run()
    }
    private val captureMutex = Mutex()
    private val latestThreeA = MutableStateFlow<TotalCaptureResult?>(null)
    private var lastPrecaptureTrace = PrecaptureTrace()
    @Volatile
    private var latestThreeAReceivedAtNs: Long = 0L
    private val closed = AtomicBoolean(false)

    private lateinit var logicalCharacteristics: CameraCharacteristics
    private lateinit var rawCharacteristics: CameraCharacteristics
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var openedPlan: OpenedRawCamera? = null
    private var openedImageFormat: Int? = null
    private var openedProvenance: SourceProvenance? = null

    @Volatile
    private var activeCapture: ActiveCapture? = null

    @RequiresPermission(Manifest.permission.CAMERA)
    suspend fun open(
        previewSurface: Surface,
        viewSize: IntSize,
        outputMaxMegapixels: Double = 12.0,
        emitDebugArtifacts: Boolean = false,
    ): OpenedRawCamera {
        check(!closed.get()) { "Controller is closed" }
        check(cameraDevice == null) { "Controller is already open" }
        val plan = planner.plan(
            endpoint,
            viewSize,
            outputMaxMegapixels,
            emitDebugArtifacts,
        )
        logicalCharacteristics = cameraManager.getCameraCharacteristics(plan.logicalCameraId)
        rawCharacteristics = plan.physicalCameraId
            ?.let(cameraManager::getCameraCharacteristics)
            ?: logicalCharacteristics
        this.previewSurface = previewSurface
        val device = openDevice(plan.logicalCameraId)
        cameraDevice = device

        var lastFailure: Throwable? = null
        for (selection in plan.rawCandidates) {
            val memory = selection.memory
            val reader = ImageReader.newInstance(
                memory.rawSize.width,
                memory.rawSize.height,
                selection.imageFormat,
                MAX_IMAGES,
            )
            reader.setOnImageAvailableListener(::onRawImageAvailable, cameraHandler)
            try {
                val preflightAccepted = configureRawSession(
                    device = device,
                    preview = previewSurface,
                    reader = reader,
                    physicalCameraId = plan.physicalCameraId,
                )
                imageReader = reader
                openedImageFormat = selection.imageFormat
                openedProvenance = selection.provenance
                startPreviewRepeating()
                return OpenedRawCamera(
                    previewSize = plan.previewSize,
                    rawSize = memory.rawSize,
                    outputScale = memory.outputScale,
                    estimatedPeakBytes = memory.estimatedPeakBytes,
                    preflightAccepted = preflightAccepted,
                    provenance = selection.provenance,
                ).also { openedPlan = it }
            } catch (failure: Throwable) {
                lastFailure = failure
                captureSession?.close()
                captureSession = null
                openedImageFormat = null
                openedProvenance = null
                reader.close()
            }
        }
        device.close()
        cameraDevice = null
        throw IllegalStateException(
            "No preview + RAW combination could be configured for ${endpoint.logicalCameraId}",
            lastFailure,
        )
    }

    suspend fun capture(
        captureId: String,
        deviceRotationDegrees: Int,
        flashMode: UserFlashMode = UserFlashMode.OFF,
        outputMirrored: Boolean = false,
        dngOutput: OutputStream? = null,
        onPhase: (CameraCapturePhase) -> Unit = {},
    ): CapturedRaw = captureMutex.withLock {
        val session = checkNotNull(captureSession) { "Camera is not open" }
        val device = checkNotNull(cameraDevice) { "Camera is not open" }
        check(activeCapture == null) { "A capture is already active" }

        val policy = FlashCapturePolicy.resolve(flashMode, endpoint.flashCapability, endpoint.lensFacing)
        val timings = mutableListOf<StageTiming>()
        val captureStart = System.nanoTime()
        onPhase(CameraCapturePhase.FOCUSING)
        val threeAResult = waitForThreeA(
            session,
            device,
            captureId,
            policy.requiresPrecapture,
            policy.aeMode(),
        )
        timings += elapsed("ae_af_precapture_convergence", captureStart)

        onPhase(CameraCapturePhase.CAPTURING)
        val active = ActiveCapture(captureId)
        activeCapture = active
        try {
            val request = createStillRequest(device, captureId, threeAResult, policy)
            val requestStart = System.nanoTime()
            session.capture(request, stillCaptureCallback, cameraHandler)
            val pair = withTimeout(CAPTURE_TIMEOUT_MS) { active.deferred.await() }
            timings += elapsed("sensor_capture_image_callback_pair", requestStart)

            try {
                val image = pair.image
                require(image.format == openedImageFormat) {
                    "Unexpected RAW format ${image.format}; session uses $openedImageFormat"
                }
                require(image.timestamp == pair.result[CaptureResult.SENSOR_TIMESTAMP]) {
                    "RAW Image.timestamp does not match CaptureResult.SENSOR_TIMESTAMP"
                }
                val effectiveResult = physicalResult(pair.result)
                val dngStart = System.nanoTime()
                if (dngOutput != null && image.format == ImageFormat.RAW_SENSOR) {
                    DngCreator(rawCharacteristics, effectiveResult).use { creator ->
                        creator.setDescription("CrudoCam V1 capture $captureId; RAW_SENSOR evidence")
                        creator.setOrientation(exifOrientation(deviceRotationDegrees))
                        creator.writeImage(dngOutput, image)
                    }
                    dngOutput.flush()
                }
                timings += elapsed("dng_write", dngStart)

                val copyStart = System.nanoTime()
                val rawPlane = copyRawPlane(image)
                timings += elapsed("payload_copy_unpack_and_hash", copyStart)
                val metadata = RawMetadataExtractor.extract(
                    endpoint = endpoint,
                    characteristics = rawCharacteristics,
                    result = effectiveResult,
                    totalResult = pair.result,
                    deviceRotationDegrees = deviceRotationDegrees,
                    rawPlane = rawPlane,
                ).copy(
                    lensFacing = endpoint.lensFacing,
                    previewMirrored = com.crudocam.core.CameraOrientation.shouldMirrorPreview(
                        endpoint.lensFacing,
                    ),
                    outputMirrored = outputMirrored,
                    flashModeRequested = flashMode,
                    flashSource = policy.source,
                    flashStateReported = flashStateName(effectiveResult[CaptureResult.FLASH_STATE]),
                    flashFired = flashFired(effectiveResult),
                    strengthRequested = endpoint.flashCapability.singleStrengthDefault
                        .takeIf { policy.usesFallback },
                    strengthReported = if (android.os.Build.VERSION.SDK_INT >= 35) {
                        effectiveResult[CaptureResult.FLASH_STRENGTH_LEVEL]
                    } else null,
                    resolvedFlashMode = policy.mode,
                    aeModeApplied = lastPrecaptureTrace.aeModeApplied,
                    precaptureTriggerFrameNumber = lastPrecaptureTrace.triggerFrameNumber,
                    precaptureTriggerTimestampNs = lastPrecaptureTrace.triggerTimestampNs,
                    convergedFrameNumber = lastPrecaptureTrace.convergedFrameNumber,
                    convergedTimestampNs = lastPrecaptureTrace.convergedTimestampNs,
                    aeStateSequence = lastPrecaptureTrace.aeStateSequence,
                    awbStateSequence = lastPrecaptureTrace.awbStateSequence,
                )
                CapturedRaw(
                    captureId = captureId,
                    plane = rawPlane,
                    metadata = metadata,
                    dngWritten = dngOutput != null && image.format == ImageFormat.RAW_SENSOR,
                    timings = timings,
                )
            } finally {
                pair.image.close()
            }
        } finally {
            activeCapture = null
            active.matcher.clear().images.forEach(Image::close)
            val reusableStart = System.nanoTime()
            runCatching { restorePreviewAfterCapture() }
            timings += elapsed("camera_reusable", reusableStart)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        activeCapture?.let { active ->
            active.matcher.clear().images.forEach(Image::close)
            active.deferred.cancel()
        }
        activeCapture = null
        runCatching { captureSession?.stopRepeating() }
        runCatching { captureSession?.abortCaptures() }
        captureSession?.close()
        imageReader?.close()
        cameraDevice?.close()
        captureSession = null
        imageReader = null
        openedImageFormat = null
        openedProvenance = null
        cameraDevice = null
        previewSurface = null
        cameraThread.quitSafely()
    }

    private suspend fun waitForThreeA(
        session: CameraCaptureSession,
        device: CameraDevice,
        captureId: String,
        forceFresh: Boolean,
        aeMode: Int,
    ): TotalCaptureResult? {
        val previous = latestThreeA.value
        if (
            !forceFresh &&
            previous != null &&
            ThreeAReusePolicy.canReuse(
                converged = isThreeAConverged(previous),
                receivedAtNs = latestThreeAReceivedAtNs,
                nowNs = System.nanoTime(),
            )
        ) {
            lastPrecaptureTrace = PrecaptureTrace(
                aeModeApplied = previous[CaptureResult.CONTROL_AE_MODE],
                convergedFrameNumber = previous.frameNumber,
                convergedTimestampNs = previous[CaptureResult.SENSOR_TIMESTAMP],
            )
            return previous
        }
        var boundary = ThreeACycleBoundary(
            frameNumber = previous?.frameNumber ?: -1,
            sensorTimestampNs = previous?.get(CaptureResult.SENSOR_TIMESTAMP),
        )
        val afModes = logicalCharacteristics[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]
            ?.toSet()
            .orEmpty()
        val requestKeys = logicalCharacteristics.availableCaptureRequestKeys
        var triggerResult: PrecaptureTriggerResult? = null
        if (forceFresh) {
            session.setRepeatingRequest(
                previewRequest(device, aeMode).build(),
                previewCaptureCallback,
                cameraHandler,
            )
            val modeApplied = withTimeout(AE_MODE_TIMEOUT_MS) {
                latestThreeA.filterNotNull().first { result ->
                    ThreeAFrameGate.isAfterBoundary(
                        result.frameNumber,
                        result[CaptureResult.SENSOR_TIMESTAMP],
                        boundary,
                    ) && result[CaptureResult.CONTROL_AE_MODE] == aeMode
                }
            }
            boundary = ThreeACycleBoundary(
                modeApplied.frameNumber,
                modeApplied[CaptureResult.SENSOR_TIMESTAMP],
            )
            check(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER in requestKeys) {
                "Fresh flash metering requires CONTROL_AE_PRECAPTURE_TRIGGER"
            }
            val tag = PrecaptureRequestTag(captureId, System.nanoTime())
            triggerResult = capturePrecaptureTrigger(
                session,
                previewRequest(device, aeMode).apply {
                    set(
                        CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                        CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START,
                    )
                    setTag(tag)
                }.build(),
                tag,
            )
            check(triggerResult.aeMode == null || triggerResult.aeMode == aeMode) {
                "Precapture request completed with unexpected AE mode ${triggerResult.aeMode}"
            }
            boundary = ThreeACycleBoundary(
                triggerResult.frameNumber,
                triggerResult.sensorTimestampNs,
            )
        }
        if (
            CaptureRequest.CONTROL_AF_TRIGGER in requestKeys &&
            CameraMetadata.CONTROL_AF_MODE_AUTO in afModes ||
            CaptureRequest.CONTROL_AF_TRIGGER in requestKeys &&
            CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes
        ) {
            val request = previewRequest(device, aeMode)
                .apply { set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START) }
                .build()
            session.capture(request, previewCaptureCallback, cameraHandler)
        }
        var postBoundaryFrameCount = 0
        val aeStates = mutableListOf<Int?>()
        val awbStates = mutableListOf<Int?>()
        val converged = withTimeoutOrNull(THREE_A_TIMEOUT_MS) {
            latestThreeA.filterNotNull().first { result ->
                val afterBoundary = ThreeAFrameGate.isAfterBoundary(
                    frameNumber = result.frameNumber,
                    sensorTimestampNs = result[CaptureResult.SENSOR_TIMESTAMP],
                    boundary = boundary,
                )
                if (!afterBoundary) {
                    false
                } else {
                    postBoundaryFrameCount++
                    aeStates += result[CaptureResult.CONTROL_AE_STATE]
                    awbStates += result[CaptureResult.CONTROL_AWB_STATE]
                    PrecaptureConvergencePolicy.accepts(
                        aeState = result[CaptureResult.CONTROL_AE_STATE],
                        awbState = result[CaptureResult.CONTROL_AWB_STATE],
                        afState = result[CaptureResult.CONTROL_AF_STATE],
                        postBoundaryFrameCount = postBoundaryFrameCount,
                    )
                }
            }
        }
        lastPrecaptureTrace = PrecaptureTrace(
            aeModeApplied = converged?.get(CaptureResult.CONTROL_AE_MODE) ?: aeMode,
            triggerFrameNumber = triggerResult?.frameNumber,
            triggerTimestampNs = triggerResult?.sensorTimestampNs,
            convergedFrameNumber = converged?.frameNumber,
            convergedTimestampNs = converged?.get(CaptureResult.SENSOR_TIMESTAMP),
            aeStateSequence = aeStates,
            awbStateSequence = awbStates,
        )
        return converged
    }

    private suspend fun capturePrecaptureTrigger(
        session: CameraCaptureSession,
        request: CaptureRequest,
        tag: PrecaptureRequestTag,
    ): PrecaptureTriggerResult {
        val completion = CompletableDeferred<PrecaptureTriggerResult>()
        val callback = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                completedRequest: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                if (completedRequest.tag != tag) return
                completion.complete(
                    PrecaptureTriggerResult(
                        frameNumber = result.frameNumber,
                        sensorTimestampNs = result[CaptureResult.SENSOR_TIMESTAMP],
                        aeMode = result[CaptureResult.CONTROL_AE_MODE],
                        aeState = result[CaptureResult.CONTROL_AE_STATE],
                        awbState = result[CaptureResult.CONTROL_AWB_STATE],
                    ),
                )
            }

            override fun onCaptureFailed(
                session: CameraCaptureSession,
                failedRequest: CaptureRequest,
                failure: CaptureFailure,
            ) {
                if (failedRequest.tag == tag) {
                    completion.completeExceptionally(
                        CameraAccessException(
                            CameraAccessException.CAMERA_ERROR,
                            "AE precapture failed: reason=${failure.reason}, " +
                                "frame=${failure.frameNumber}",
                        ),
                    )
                }
            }
        }
        session.capture(request, callback, cameraHandler)
        return withTimeout(PRECAPTURE_REQUEST_TIMEOUT_MS) { completion.await() }
    }

    private fun startPreviewRepeating() {
        val session = checkNotNull(captureSession)
        val device = checkNotNull(cameraDevice)
        session.setRepeatingRequest(
            previewRequest(device).build(),
            previewCaptureCallback,
            cameraHandler,
        )
    }

    private fun restorePreviewAfterCapture() {
        val session = checkNotNull(captureSession)
        val device = checkNotNull(cameraDevice)
        if (CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER in
            logicalCharacteristics.availableCaptureRequestKeys
        ) {
            session.capture(
                previewRequest(device).apply {
                    set(
                        CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                        CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_CANCEL,
                    )
                }.build(),
                previewCaptureCallback,
                cameraHandler,
            )
        }
        startPreviewRepeating()
    }

    private fun previewRequest(
        device: CameraDevice,
        aeMode: Int = CameraMetadata.CONTROL_AE_MODE_ON,
    ): CaptureRequest.Builder =
        device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(checkNotNull(previewSurface))
            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AE_MODE, aeMode)
            set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            val afModes = logicalCharacteristics[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]
                ?.toSet()
                .orEmpty()
            when {
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes ->
                    set(
                        CaptureRequest.CONTROL_AF_MODE,
                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                    )
                CameraMetadata.CONTROL_AF_MODE_AUTO in afModes ->
                    set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
            }
        }

    private fun createStillRequest(
        device: CameraDevice,
        captureId: String,
        threeAResult: TotalCaptureResult?,
        policy: com.crudocam.core.ResolvedFlashPolicy,
    ): CaptureRequest = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
        addTarget(checkNotNull(imageReader).surface)
        set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        set(CaptureRequest.CONTROL_AE_MODE, policy.aeMode())
        set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
        val requestKeys = logicalCharacteristics.availableCaptureRequestKeys
        if (
            (!policy.requiresPrecapture ||
                policy.mode == com.crudocam.core.ResolvedFlashMode.HARDWARE_SINGLE_FALLBACK) &&
            CaptureRequest.CONTROL_AE_LOCK in requestKeys &&
            logicalCharacteristics[CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE] == true
        ) {
            set(CaptureRequest.CONTROL_AE_LOCK, true)
        }
        if (
            (!policy.requiresPrecapture ||
                policy.mode == com.crudocam.core.ResolvedFlashMode.HARDWARE_SINGLE_FALLBACK) &&
            CaptureRequest.CONTROL_AWB_LOCK in requestKeys &&
            logicalCharacteristics[CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE] == true
        ) {
            set(CaptureRequest.CONTROL_AWB_LOCK, true)
        }
        if (!policy.requiresPrecapture) {
            applyThreeASnapshotIfSupported(logicalCharacteristics, threeAResult)
        }
        if (
            policy.mode == com.crudocam.core.ResolvedFlashMode.HARDWARE_SINGLE_FALLBACK &&
            CaptureRequest.FLASH_MODE in requestKeys
        ) {
            set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_SINGLE)
            if (
                android.os.Build.VERSION.SDK_INT >= 35 &&
                CaptureRequest.FLASH_STRENGTH_LEVEL in requestKeys
            ) {
                endpoint.flashCapability.singleStrengthDefault?.let {
                    set(CaptureRequest.FLASH_STRENGTH_LEVEL, it)
                }
            }
        } else if (CaptureRequest.FLASH_MODE in requestKeys) {
            set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
        }
        val shadingModes =
            rawCharacteristics[CameraCharacteristics.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES]
                ?.toSet()
                .orEmpty()
        if (
            CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE in requestKeys &&
            CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON in shadingModes
        ) {
            set(
                CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE,
                CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON,
            )
        }
        if (
            android.os.Build.VERSION.SDK_INT >= 31 &&
            CaptureRequest.SENSOR_PIXEL_MODE in requestKeys
        ) {
            set(CaptureRequest.SENSOR_PIXEL_MODE, CameraMetadata.SENSOR_PIXEL_MODE_DEFAULT)
        }
        setTag(captureId)
    }.build()

    private val previewCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            latestThreeAReceivedAtNs = System.nanoTime()
            latestThreeA.value = result
        }
    }

    private val stillCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            val active = activeCapture ?: return
            if (request.tag != active.captureId) return
            val timestamp = result[CaptureResult.SENSOR_TIMESTAMP]
                ?: return active.deferred.completeExceptionally(
                    IllegalStateException("Still TotalCaptureResult is missing SENSOR_TIMESTAMP"),
                ).let {}
            active.matcher.putResult(timestamp, result)?.let(active::complete)
        }

        override fun onCaptureFailed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            failure: CaptureFailure,
        ) {
            activeCapture?.deferred?.completeExceptionally(
                CameraAccessException(
                    CameraAccessException.CAMERA_ERROR,
                    "RAW capture failed: reason=${failure.reason}, frame=${failure.frameNumber}",
                ),
            )
        }
    }

    private fun onRawImageAvailable(reader: ImageReader) {
        val image = reader.acquireNextImage() ?: return
        val active = activeCapture
        if (active == null) {
            image.close()
            return
        }
        active.matcher.putImage(image.timestamp, image)?.let(active::complete)
    }

    @RequiresPermission(Manifest.permission.CAMERA)
    private suspend fun openDevice(cameraId: String): CameraDevice =
        suspendCancellableCoroutine { continuation ->
            val callback = object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (continuation.isActive) continuation.resume(camera)
                    else camera.close()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            CameraAccessException(
                                CameraAccessException.CAMERA_DISCONNECTED,
                                "Camera $cameraId disconnected while opening",
                            ),
                        )
                    }
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            CameraAccessException(error, "Unable to open camera $cameraId"),
                        )
                    }
                }
            }
            try {
                cameraManager.openCamera(cameraId, cameraExecutor, callback)
            } catch (security: SecurityException) {
                continuation.resumeWithException(
                    SecurityException("CAMERA permission was revoked while opening $cameraId", security),
                )
            }
            continuation.invokeOnCancellation { cameraDevice?.close() }
        }

    private suspend fun configureRawSession(
        device: CameraDevice,
        preview: Surface,
        reader: ImageReader,
        physicalCameraId: String?,
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val outputs = listOf(
            OutputConfiguration(preview),
            OutputConfiguration(reader.surface).apply {
                if (physicalCameraId != null) setPhysicalCameraId(physicalCameraId)
            },
        )
        lateinit var sessionConfiguration: SessionConfiguration
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                captureSession = session
                if (continuation.isActive) continuation.resume(true)
                else session.close()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                session.close()
                if (continuation.isActive) {
                    continuation.resumeWithException(
                        IllegalStateException("Camera rejected preview + RAW session"),
                    )
                }
            }
        }
        sessionConfiguration = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            outputs,
            cameraExecutor,
            callback,
        )
        val accepted = runCatching {
            device.isSessionConfigurationSupported(sessionConfiguration)
        }.getOrDefault(true)
        if (!accepted) {
            continuation.resumeWithException(
                IllegalStateException("isSessionConfigurationSupported returned false"),
            )
            return@suspendCancellableCoroutine
        }
        device.createCaptureSession(sessionConfiguration)
        continuation.invokeOnCancellation { captureSession?.close() }
    }

    @Suppress("DEPRECATION")
    private fun physicalResult(total: TotalCaptureResult): CaptureResult {
        val physicalId = endpoint.physicalCameraId ?: return total
        return if (android.os.Build.VERSION.SDK_INT >= 35) {
            total.physicalCameraTotalResults[physicalId] ?: total
        } else {
            total.physicalCameraResults[physicalId] ?: total
        }
    }

    private fun copyRawPlane(image: Image): RawPlane {
        require(image.planes.size == 1) { "Public RAW formats must contain exactly one plane" }
        val plane = image.planes.single()
        val buffer = plane.buffer.duplicate()
        buffer.rewind()
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val imageCrop = image.cropRect
        val crop = CaptureFraming.centerCrop(
            IntRect(imageCrop.left, imageCrop.top, imageCrop.right, imageCrop.bottom),
        )
        if (image.format != ImageFormat.RAW_SENSOR) {
            return PackedRawDecoder.decode(
                packed = bytes,
                size = IntSize(image.width, image.height),
                crop = crop,
                rowStride = plane.rowStride,
                timestampNs = image.timestamp,
                provenance = checkNotNull(openedProvenance),
            )
        }
        val byteOrder = if (buffer.order() == ByteOrder.LITTLE_ENDIAN) {
            RawByteOrder.LITTLE_ENDIAN
        } else {
            RawByteOrder.BIG_ENDIAN
        }
        return RawPlane(
            bytes = bytes,
            size = IntSize(image.width, image.height),
            crop = crop,
            rowStride = plane.rowStride,
            pixelStride = plane.pixelStride,
            byteOrder = byteOrder,
            timestampNs = image.timestamp,
            sha256 = sha256(bytes),
            provenance = checkNotNull(openedProvenance),
        )
    }

    private fun exifOrientation(deviceRotationDegrees: Int): Int {
        val sensor = rawCharacteristics[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0
        return when (
            CameraOrientation.relativeRotation(sensor, deviceRotationDegrees, endpoint.lensFacing)
        ) {
            90 -> 6
            180 -> 3
            270 -> 8
            else -> 1
        }
    }

    private fun isThreeAConverged(result: TotalCaptureResult): Boolean {
        val af = result[CaptureResult.CONTROL_AF_STATE]
        val ae = result[CaptureResult.CONTROL_AE_STATE]
        val awb = result[CaptureResult.CONTROL_AWB_STATE]
        val afReady = af == null ||
            af == CameraMetadata.CONTROL_AF_STATE_INACTIVE ||
            af == CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
            af == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED ||
            af == CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
        val aeReady = ae == null ||
            ae == CameraMetadata.CONTROL_AE_STATE_CONVERGED ||
            ae == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED ||
            ae == CameraMetadata.CONTROL_AE_STATE_LOCKED
        val awbReady = awb == null ||
            awb == CameraMetadata.CONTROL_AWB_STATE_CONVERGED ||
            awb == CameraMetadata.CONTROL_AWB_STATE_LOCKED
        return afReady && aeReady && awbReady
    }

    private fun elapsed(name: String, startNs: Long): StageTiming =
        StageTiming(name, (System.nanoTime() - startNs) / 1_000_000.0)

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private data class ActiveCapture(
        val captureId: String,
        val matcher: PendingCaptureMatcher<Image, TotalCaptureResult> = PendingCaptureMatcher(),
        val deferred: CompletableDeferred<CapturePair<Image, TotalCaptureResult>> =
            CompletableDeferred(),
    ) {
        fun complete(pair: CapturePair<Image, TotalCaptureResult>) {
            if (!deferred.complete(pair)) pair.image.close()
        }
    }

    private companion object {
        const val MAX_IMAGES = 2
        const val THREE_A_TIMEOUT_MS = 1_500L
        const val AE_MODE_TIMEOUT_MS = 750L
        const val PRECAPTURE_REQUEST_TIMEOUT_MS = 1_000L
        const val CAPTURE_TIMEOUT_MS = 5_000L
    }
}
