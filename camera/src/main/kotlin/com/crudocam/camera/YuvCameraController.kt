package com.crudocam.camera

import android.Manifest
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.DataSpace
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.annotation.RequiresPermission
import com.crudocam.core.CameraEndpoint
import com.crudocam.core.CameraOrientation
import com.crudocam.core.FlashCapturePolicy
import com.crudocam.core.AppliedCaptureControls
import com.crudocam.core.IntRect
import com.crudocam.core.IntSize
import com.crudocam.core.StageTiming
import com.crudocam.core.YuvColorMatrix
import com.crudocam.core.YuvFrame
import com.crudocam.core.YuvMetadata
import com.crudocam.core.YuvPlane
import com.crudocam.core.YuvRange
import com.crudocam.core.UserFlashMode
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.pow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

data class OpenedYuvCamera(
    val previewSize: IntSize,
    val captureSize: IntSize,
    val estimatedPeakBytes: Long,
)

/**
 * Compatibility path for devices whose public Camera2 HAL does not expose RAW_SENSOR.
 * The still target is exclusively YUV_420_888 and the request disables optional ISP stages
 * whenever the HAL advertises a real OFF mode.
 */
class YuvCameraController(
    context: Context,
    private val endpoint: CameraEndpoint,
) : AutoCloseable {
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val planner = YuvStreamPlanner(context)
    private val cameraThread = HandlerThread("CrudoCam-Camera2-YUV").apply { start() }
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

    private lateinit var characteristics: CameraCharacteristics
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null

    @Volatile
    private var activeCapture: ActiveCapture? = null

    @RequiresPermission(Manifest.permission.CAMERA)
    suspend fun open(
        previewSurface: Surface,
        viewSize: IntSize,
        outputMaxMegapixels: Double = 12.0,
        targetAspectRatio: Double? = null,
    ): OpenedYuvCamera {
        check(!closed.get())
        val plan = planner.plan(endpoint, viewSize, outputMaxMegapixels, targetAspectRatio)
        characteristics = endpoint.physicalCameraId
            ?.let(cameraManager::getCameraCharacteristics)
            ?: cameraManager.getCameraCharacteristics(endpoint.logicalCameraId)
        this.previewSurface = previewSurface
        val device = openDevice(plan.logicalCameraId)
        cameraDevice = device

        var lastFailure: Throwable? = null
        for (selection in plan.yuvCandidates) {
            val reader = ImageReader.newInstance(
                selection.size.width,
                selection.size.height,
                ImageFormat.YUV_420_888,
                MAX_IMAGES,
            )
            reader.setOnImageAvailableListener(::onImageAvailable, cameraHandler)
            try {
                configureSession(device, previewSurface, reader, plan.physicalCameraId)
                imageReader = reader
                startPreviewRepeating()
                return OpenedYuvCamera(
                    previewSize = plan.previewSize,
                    captureSize = selection.size,
                    estimatedPeakBytes = selection.estimatedPeakBytes,
                )
            } catch (failure: Throwable) {
                lastFailure = failure
                reader.close()
            }
        }
        device.close()
        cameraDevice = null
        throw IllegalStateException("No preview + YUV combination could be configured", lastFailure)
    }

    suspend fun capture(
        captureId: String,
        deviceRotationDegrees: Int,
        flashMode: UserFlashMode = UserFlashMode.OFF,
        outputMirrored: Boolean = false,
        onPhase: (CameraCapturePhase) -> Unit = {},
    ): CapturedYuv = captureMutex.withLock {
        val session = checkNotNull(captureSession) { "Camera is not open" }
        val device = checkNotNull(cameraDevice) { "Camera is not open" }
        val policy = FlashCapturePolicy.resolve(flashMode, endpoint.flashCapability, endpoint.lensFacing)
        val timings = mutableListOf<StageTiming>()

        onPhase(CameraCapturePhase.FOCUSING)
        val focusStart = System.nanoTime()
        val threeAResult = waitForThreeA(
            session,
            device,
            captureId,
            policy.requiresPrecapture,
            policy.aeMode(),
        )
        timings += elapsed("ae_af_precapture_convergence", focusStart)

        onPhase(CameraCapturePhase.CAPTURING)
        val active = ActiveCapture(captureId)
        activeCapture = active
        try {
            val callbackStart = System.nanoTime()
            val stillRequest = createStillRequest(device, captureId, threeAResult, policy)
            session.capture(stillRequest, stillCallback, cameraHandler)
            val pair = withTimeout(CAPTURE_TIMEOUT_MS) { active.deferred.await() }
            timings += elapsed("sensor_capture_image_callback_pair", callbackStart)
            try {
                require(pair.image.timestamp == pair.result[CaptureResult.SENSOR_TIMESTAMP]) {
                    "YUV Image.timestamp does not match CaptureResult.SENSOR_TIMESTAMP"
                }
                val copyStart = System.nanoTime()
                val frame = copyFrame(pair.image)
                timings += elapsed("payload_copy_and_hash", copyStart)
                CapturedYuv(
                    captureId = captureId,
                    frame = frame,
                    metadata = YuvMetadata(
                        cameraId = endpoint.logicalCameraId,
                        physicalCameraId = endpoint.physicalCameraId,
                        sensorTimestampNs = frame.timestampNs,
                        frameNumber = pair.result.frameNumber,
                        sensorOrientationDegrees =
                            characteristics[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0,
                        deviceRotationDegrees = deviceRotationDegrees,
                        dataSpace = dataSpace(pair.image),
                        colorMatrix = frame.colorMatrix,
                        range = frame.range,
                        iso = pair.result[CaptureResult.SENSOR_SENSITIVITY],
                        exposureTimeNs = pair.result[CaptureResult.SENSOR_EXPOSURE_TIME],
                        focalLengthMm = pair.result[CaptureResult.LENS_FOCAL_LENGTH],
                        lensFacing = endpoint.lensFacing,
                        previewMirrored = com.crudocam.core.CameraOrientation.shouldMirrorPreview(
                            endpoint.lensFacing,
                        ),
                        outputMirrored = outputMirrored,
                        flashModeRequested = flashMode,
                        flashSource = policy.source,
                        flashStateReported = flashStateName(pair.result[CaptureResult.FLASH_STATE]),
                        flashFired = flashFired(pair.result),
                        strengthRequested = endpoint.flashCapability.singleStrengthDefault
                            .takeIf { policy.usesFallback },
                        strengthReported = if (Build.VERSION.SDK_INT >= 35) {
                            pair.result[CaptureResult.FLASH_STRENGTH_LEVEL]
                        } else null,
                        resolvedFlashMode = policy.mode,
                        aeModeApplied = lastPrecaptureTrace.aeModeApplied,
                        precaptureTriggerFrameNumber = lastPrecaptureTrace.triggerFrameNumber,
                        precaptureTriggerTimestampNs = lastPrecaptureTrace.triggerTimestampNs,
                        convergedFrameNumber = lastPrecaptureTrace.convergedFrameNumber,
                        convergedTimestampNs = lastPrecaptureTrace.convergedTimestampNs,
                        aeStateSequence = lastPrecaptureTrace.aeStateSequence,
                        awbStateSequence = lastPrecaptureTrace.awbStateSequence,
                        appliedControls = captureControls(stillRequest, pair.result),
                        provenance = frame.provenance,
                    ),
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
        activeCapture?.let {
            it.matcher.clear().images.forEach(Image::close)
            it.deferred.cancel()
        }
        activeCapture = null
        runCatching { captureSession?.stopRepeating() }
        runCatching { captureSession?.abortCaptures() }
        captureSession?.close()
        imageReader?.close()
        cameraDevice?.close()
        captureSession = null
        imageReader = null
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
                converged = threeAConverged(previous),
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
        val requestKeys = characteristics.availableCaptureRequestKeys
        var triggerResult: PrecaptureTriggerResult? = null
        if (forceFresh) {
            session.setRepeatingRequest(
                previewRequest(device, aeMode).build(),
                previewCallback,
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
        val afModes = characteristics[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]
            ?.toSet()
            .orEmpty()
        if (
            CaptureRequest.CONTROL_AF_TRIGGER in requestKeys &&
            (
                CameraMetadata.CONTROL_AF_MODE_AUTO in afModes ||
                    CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes
                )
        ) {
            session.capture(
                previewRequest(device, aeMode)
                    .apply {
                        set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                    }
                    .build(),
                previewCallback,
                cameraHandler,
            )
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
        session.setRepeatingRequest(previewRequest(device).build(), previewCallback, cameraHandler)
    }

    private fun restorePreviewAfterCapture() {
        val session = checkNotNull(captureSession)
        val device = checkNotNull(cameraDevice)
        if (CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER in
            characteristics.availableCaptureRequestKeys
        ) {
            session.capture(
                previewRequest(device).apply {
                    set(
                        CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                        CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_CANCEL,
                    )
                }.build(),
                previewCallback,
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
            val modes = characteristics[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]
                ?.toSet()
                .orEmpty()
            when {
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in modes ->
                    set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                CameraMetadata.CONTROL_AF_MODE_AUTO in modes ->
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
        if (!policy.requiresPrecapture) {
            applyThreeASnapshotIfSupported(characteristics, threeAResult)
        }
        val keys = characteristics.availableCaptureRequestKeys
        if (
            policy.mode == com.crudocam.core.ResolvedFlashMode.HARDWARE_SINGLE_FALLBACK &&
            CaptureRequest.FLASH_MODE in keys
        ) {
            set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_SINGLE)
            if (
                Build.VERSION.SDK_INT >= 35 &&
                CaptureRequest.FLASH_STRENGTH_LEVEL in keys
            ) {
                endpoint.flashCapability.singleStrengthDefault?.let {
                    set(CaptureRequest.FLASH_STRENGTH_LEVEL, it)
                }
            }
        } else if (CaptureRequest.FLASH_MODE in keys) {
            set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
        }
        setIfSupported(
            key = CaptureRequest.EDGE_MODE,
            desired = CameraMetadata.EDGE_MODE_OFF,
            available = characteristics[CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES],
            keys = keys,
        )
        setIfSupported(
            key = CaptureRequest.NOISE_REDUCTION_MODE,
            desired = CameraMetadata.NOISE_REDUCTION_MODE_OFF,
            available = characteristics[CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES],
            keys = keys,
        )
        setIfSupported(
            key = CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
            desired = CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF,
            available = characteristics[CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES],
            keys = keys,
        )
        setIfSupported(
            key = CaptureRequest.SHADING_MODE,
            desired = CameraMetadata.SHADING_MODE_OFF,
            available = characteristics[CameraCharacteristics.SHADING_AVAILABLE_MODES],
            keys = keys,
        )
        setIfSupported(
            key = CaptureRequest.HOT_PIXEL_MODE,
            desired = CameraMetadata.HOT_PIXEL_MODE_OFF,
            available = characteristics[CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES],
            keys = keys,
        )
        if (CaptureRequest.CONTROL_ENABLE_ZSL in keys) {
            set(CaptureRequest.CONTROL_ENABLE_ZSL, false)
        }
        val sceneModes = characteristics[CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES]
            ?.toSet()
            .orEmpty()
        if (
            CaptureRequest.CONTROL_SCENE_MODE in keys &&
            CameraMetadata.CONTROL_SCENE_MODE_DISABLED in sceneModes
        ) {
            set(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_DISABLED)
        }
        setSrgbTonemapIfSupported(keys)
        setTag(captureId)
    }.build()

    private fun <T> CaptureRequest.Builder.setIfSupported(
        key: CaptureRequest.Key<T>,
        desired: T,
        available: IntArray?,
        keys: List<CaptureRequest.Key<*>>,
    ) {
        if (key in keys && desired is Int && available?.contains(desired) == true) {
            @Suppress("UNCHECKED_CAST")
            set(key as CaptureRequest.Key<Int>, desired)
        }
    }

    private fun CaptureRequest.Builder.setSrgbTonemapIfSupported(
        keys: List<CaptureRequest.Key<*>>,
    ) {
        val modes = characteristics[CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES]
            ?.toSet()
            .orEmpty()
        if (
            CaptureRequest.TONEMAP_MODE !in keys ||
            CaptureRequest.TONEMAP_CURVE !in keys ||
            CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE !in modes
        ) {
            return
        }
        val points = (characteristics[CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS] ?: 16)
            .coerceIn(2, 32)
        val curve = FloatArray(points * 2)
        for (index in 0 until points) {
            val linear = index.toDouble() / (points - 1)
            val srgb = if (linear <= 0.0031308) {
                12.92 * linear
            } else {
                1.055 * linear.pow(1.0 / 2.4) - 0.055
            }
            curve[index * 2] = linear.toFloat()
            curve[index * 2 + 1] = srgb.toFloat()
        }
        set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
        set(CaptureRequest.TONEMAP_CURVE, TonemapCurve(curve, curve, curve))
    }

    private fun captureControls(
        request: CaptureRequest,
        result: TotalCaptureResult,
    ): AppliedCaptureControls {
        val supported = characteristics.availableCaptureRequestKeys.map { it.name }.sorted()
        val requested = linkedMapOf<String, String>()
        val reported = linkedMapOf<String, String?>()

        fun record(name: String, requestedValue: Any?, reportedValue: Any?) {
            if (requestedValue != null) requested[name] = requestedValue.toString()
            reported[name] = reportedValue?.toString()
        }
        record("EDGE_MODE", request[CaptureRequest.EDGE_MODE], result[CaptureResult.EDGE_MODE])
        record(
            "NOISE_REDUCTION_MODE",
            request[CaptureRequest.NOISE_REDUCTION_MODE],
            result[CaptureResult.NOISE_REDUCTION_MODE],
        )
        record(
            "COLOR_CORRECTION_ABERRATION_MODE",
            request[CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE],
            result[CaptureResult.COLOR_CORRECTION_ABERRATION_MODE],
        )
        record("SHADING_MODE", request[CaptureRequest.SHADING_MODE], result[CaptureResult.SHADING_MODE])
        record(
            "HOT_PIXEL_MODE",
            request[CaptureRequest.HOT_PIXEL_MODE],
            result[CaptureResult.HOT_PIXEL_MODE],
        )
        record(
            "CONTROL_ENABLE_ZSL",
            request[CaptureRequest.CONTROL_ENABLE_ZSL],
            result[CaptureResult.CONTROL_ENABLE_ZSL],
        )
        record(
            "CONTROL_SCENE_MODE",
            request[CaptureRequest.CONTROL_SCENE_MODE],
            result[CaptureResult.CONTROL_SCENE_MODE],
        )
        record("TONEMAP_MODE", request[CaptureRequest.TONEMAP_MODE], result[CaptureResult.TONEMAP_MODE])
        return AppliedCaptureControls(
            supported = supported,
            requested = requested,
            reported = reported,
        )
    }

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            latestThreeAReceivedAtNs = System.nanoTime()
            latestThreeA.value = result
        }
    }

    private val stillCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            val active = activeCapture ?: return
            if (request.tag != active.captureId) return
            val timestamp = result[CaptureResult.SENSOR_TIMESTAMP]
            if (timestamp == null) {
                active.deferred.completeExceptionally(
                    IllegalStateException("YUV TotalCaptureResult is missing SENSOR_TIMESTAMP"),
                )
            } else {
                active.matcher.putResult(timestamp, result)?.let(active::complete)
            }
        }

        override fun onCaptureFailed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            failure: CaptureFailure,
        ) {
            activeCapture?.deferred?.completeExceptionally(
                CameraAccessException(
                    CameraAccessException.CAMERA_ERROR,
                    "YUV capture failed: reason=${failure.reason}, frame=${failure.frameNumber}",
                ),
            )
        }
    }

    private fun onImageAvailable(reader: ImageReader) {
        val image = reader.acquireNextImage() ?: return
        val active = activeCapture
        if (active == null) {
            image.close()
        } else {
            active.matcher.putImage(image.timestamp, image)?.let(active::complete)
        }
    }

    @RequiresPermission(Manifest.permission.CAMERA)
    private suspend fun openDevice(cameraId: String): CameraDevice =
        suspendCancellableCoroutine { continuation ->
            val callback = object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (continuation.isActive) continuation.resume(camera) else camera.close()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            CameraAccessException(
                                CameraAccessException.CAMERA_DISCONNECTED,
                                "Camera $cameraId disconnected",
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
                continuation.resumeWithException(security)
            }
        }

    private suspend fun configureSession(
        device: CameraDevice,
        preview: Surface,
        reader: ImageReader,
        physicalCameraId: String?,
    ) = suspendCancellableCoroutine { continuation ->
        val outputs = listOf(
            OutputConfiguration(preview),
            OutputConfiguration(reader.surface).apply {
                if (physicalCameraId != null) setPhysicalCameraId(physicalCameraId)
            },
        )
        lateinit var configuration: SessionConfiguration
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                captureSession = session
                if (continuation.isActive) continuation.resume(Unit) else session.close()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                session.close()
                if (continuation.isActive) {
                    continuation.resumeWithException(
                        IllegalStateException("Camera rejected preview + YUV session"),
                    )
                }
            }
        }
        configuration = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            outputs,
            cameraExecutor,
            callback,
        )
        val accepted = runCatching {
            device.isSessionConfigurationSupported(configuration)
        }.getOrDefault(true)
        if (!accepted) {
            continuation.resumeWithException(
                IllegalStateException("isSessionConfigurationSupported returned false"),
            )
        } else {
            device.createCaptureSession(configuration)
        }
    }

    private fun copyFrame(image: Image): YuvFrame {
        require(image.format == ImageFormat.YUV_420_888)
        require(image.planes.size == 3)
        val planes = image.planes.map { plane ->
            val buffer = plane.buffer.duplicate()
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            YuvPlane(bytes, plane.rowStride, plane.pixelStride)
        }
        val dataSpace = dataSpace(image)
        val color = colorMatrix(dataSpace)
        val range = colorRange(dataSpace)
        val digest = MessageDigest.getInstance("SHA-256")
        planes.forEach { digest.update(it.bytes) }
        val crop = image.cropRect
        val framedCrop = CaptureFraming.centerCrop(
            IntRect(crop.left, crop.top, crop.right, crop.bottom),
        )
        return YuvFrame(
            size = IntSize(image.width, image.height),
            crop = framedCrop,
            y = planes[0],
            u = planes[1],
            v = planes[2],
            timestampNs = image.timestamp,
            sha256 = digest.digest().joinToString("") { "%02x".format(it) },
            colorMatrix = color,
            range = range,
        )
    }

    private fun dataSpace(image: Image): Int =
        if (Build.VERSION.SDK_INT >= 33) image.dataSpace else 0

    private fun colorMatrix(dataSpace: Int): YuvColorMatrix {
        if (Build.VERSION.SDK_INT < 33) return YuvColorMatrix.BT601
        return when (DataSpace.getStandard(dataSpace)) {
            DataSpace.STANDARD_BT709 -> YuvColorMatrix.BT709
            DataSpace.STANDARD_BT2020,
            DataSpace.STANDARD_BT2020_CONSTANT_LUMINANCE,
            -> YuvColorMatrix.BT2020
            else -> YuvColorMatrix.BT601
        }
    }

    private fun colorRange(dataSpace: Int): YuvRange {
        if (Build.VERSION.SDK_INT < 33) return YuvRange.UNKNOWN
        return when (DataSpace.getRange(dataSpace)) {
            DataSpace.RANGE_FULL -> YuvRange.FULL
            DataSpace.RANGE_LIMITED -> YuvRange.LIMITED
            else -> YuvRange.UNKNOWN
        }
    }

    private fun threeAConverged(result: TotalCaptureResult): Boolean {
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

    private fun elapsed(name: String, startedNs: Long): StageTiming =
        StageTiming(name, (System.nanoTime() - startedNs) / 1_000_000.0)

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
