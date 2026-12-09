package com.crudocam.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.location.LocationManager
import android.os.Build
import android.view.Surface
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.crudocam.app.settings.SettingsDefaults
import com.crudocam.app.settings.UserSettings
import com.crudocam.app.settings.UserSettingsRepository
import com.crudocam.camera.CameraCapabilityProbe
import com.crudocam.camera.CameraStreamPlanner
import com.crudocam.camera.CapturedRaw
import com.crudocam.camera.CapturedYuv
import com.crudocam.camera.RawCameraController
import com.crudocam.camera.YuvCameraController
import com.crudocam.camera.YuvStreamPlanner
import com.crudocam.core.CameraCapability
import com.crudocam.core.CameraEndpoint
import com.crudocam.core.CaptureEvidence
import com.crudocam.core.CaptureMode
import com.crudocam.core.IntSize
import com.crudocam.core.LensFacing
import com.crudocam.core.PipelineConfig
import com.crudocam.core.StageTiming
import com.crudocam.core.SourceProvenance
import com.crudocam.core.UserFlashMode
import com.crudocam.pipeline.RawPipeline
import com.crudocam.pipeline.YuvPipeline
import com.crudocam.storage.CaptureDiagnostics
import com.crudocam.storage.CaptureCoordinates
import com.crudocam.storage.CaptureCatalogEntry
import com.crudocam.storage.CaptureCatalogRepository
import com.crudocam.storage.CaptureFailureDiagnostics
import com.crudocam.storage.CatalogCaptureStatus
import com.crudocam.storage.DebugBundleWriter
import com.crudocam.storage.GalleryMediaStoreRepository
import com.crudocam.storage.GalleryPhoto
import com.crudocam.storage.MediaStoreExporter
import com.crudocam.storage.PendingMediaOutput
import com.crudocam.storage.PreviewReferenceStore
import com.crudocam.storage.RgbJpegEncoder
import com.crudocam.storage.YuvCaptureDiagnostics
import com.crudocam.storage.YuvCaptureFailureDiagnostics
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn

class CrudoCamViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val _state = MutableStateFlow<CaptureUiState>(CaptureUiState.PermissionRequired)
    val state: StateFlow<CaptureUiState> = _state.asStateFlow()
    private val _captureAcquired = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val captureAcquired: SharedFlow<Unit> = _captureAcquired
    val screenFlash = ScreenFlashCoordinator()
    @Volatile
    private var lastScreenFlashRestoreResult: ScreenFlashRestoreResult? = null
    @Volatile
    private var lastPipelineSummary: String? = null
    private val performanceHistory = CapturePerformanceHistory()

    private val processingDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val acquisitionGate = FifoAcquisitionGate()
    private val captureSequence = AtomicLong()
    private val payloadSlots = Semaphore(2)
    private val jobTracker = CaptureJobTracker(maxActiveJobs = 8)
    private val rawPipeline = RawPipeline()
    private val yuvPipeline = YuvPipeline()
    private val settingsRepository = UserSettingsRepository(application)
    val settings: StateFlow<UserSettings> = settingsRepository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SettingsDefaults.value,
    )
    private val mediaStore = MediaStoreExporter(application)
    private val debugBundles = DebugBundleWriter(application)
    private val catalog = CaptureCatalogRepository(application.filesDir.resolve("catalog"))
    private val previewReferences = PreviewReferenceStore(
        application.filesDir.resolve("preview-references"),
    )
    private val gallery = GalleryMediaStoreRepository(application, catalog, previewReferences)

    private var reportCamera: CameraCapability? = null
    private var endpointsByFacing: Map<LensFacing, CameraEndpoint> = emptyMap()
    private var activeLensFacing: LensFacing = LensFacing.BACK
    private var rawController: RawCameraController? = null
    private var yuvController: YuvCameraController? = null
    private var previewSurface: Surface? = null
    private val previewAttachmentGuard = PreviewAttachmentGuard()
    private var cameraJob: Job? = null
    private var generation = 0
    private val selectedAspectRatio = CaptureAspectRatio.FOUR_THREE

    init {
        viewModelScope.launch {
            if (settingsRepository.migrateInvalidPreviewComparison()) {
                deleteAllPreviewReferences()
            }
            cleanupExpiredPreviews(settingsRepository.settings.first())
        }
    }

    fun onPermissionResult(granted: Boolean) {
        if (!granted) {
            closeCameraResources()
            _state.value = CaptureUiState.PermissionRequired
            return
        }
        if (shouldStartCapabilityScan(granted, _state.value)) scan()
    }

    fun retry() {
        if (hasCameraPermission()) scan() else _state.value = CaptureUiState.PermissionRequired
    }

    @SuppressLint("MissingPermission")
    private fun scan() {
        if (!hasCameraPermission()) {
            _state.value = CaptureUiState.PermissionRequired
            return
        }
        cameraJob?.cancel()
        closeCameraResources()
        cameraJob = viewModelScope.launch {
            _state.value = CaptureUiState.Scanning
            runCatching {
                withContext(Dispatchers.Default) {
                    CameraCapabilityProbe(getApplication()).createReport()
                }
            }.onSuccess { report ->
                val lastPhoto = withContext(Dispatchers.IO) { mediaStore.latestJpeg() }
                val endpoint = report.backEndpoint
                if (endpoint == null) {
                    _state.value = CaptureUiState.Error("No hay una cámara trasera utilizable.")
                    return@onSuccess
                }
                reportCamera = report.cameras.firstOrNull {
                    it.cameraId == (endpoint.physicalCameraId ?: endpoint.logicalCameraId)
                }
                endpointsByFacing = listOfNotNull(report.backEndpoint, report.frontEndpoint)
                    .associateBy(CameraEndpoint::lensFacing)
                activeLensFacing = endpoint.lensFacing
                _state.value = CaptureUiState.Ready(
                    endpoint = endpoint,
                    frontEndpoint = endpointsByFacing[LensFacing.FRONT],
                    backEndpoint = endpointsByFacing[LensFacing.BACK],
                    flashMode = resolvedPersistedFlashMode(endpoint),
                    aspectRatio = selectedAspectRatio,
                    previewGeneration = generation,
                    lastPhotoUri = lastPhoto,
                )
            }.onFailure { failure ->
                if (failure !is CancellationException) {
                    _state.value = CaptureUiState.Error(
                        failure.message ?: "No se pudo inspeccionar la cámara.",
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun attachPreview(
        surfaceTexture: SurfaceTexture,
        viewWidth: Int,
        viewHeight: Int,
    ): IntSize? {
        val ready = _state.value as? CaptureUiState.Ready ?: return null
        if (ready.opened != null || cameraJob?.isActive == true) return ready.opened?.previewSize
        val endpoint = ready.endpoint
        val viewSize = IntSize(viewWidth.coerceAtLeast(1), viewHeight.coerceAtLeast(1))
        previewAttachmentGuard.attach(surfaceTexture)
        return when (endpoint.captureMode) {
            CaptureMode.DEGRADED_YUV -> attachYuvPreview(
                ready,
                endpoint,
                surfaceTexture,
                viewSize,
            )
            CaptureMode.OFFICIAL_RAW,
            CaptureMode.EXPERIMENTAL_RAW,
            -> attachRawPreview(ready, endpoint, surfaceTexture, viewSize)
        }
    }

    @SuppressLint("MissingPermission")
    private fun attachRawPreview(
        ready: CaptureUiState.Ready,
        endpoint: CameraEndpoint,
        surfaceTexture: SurfaceTexture,
        viewSize: IntSize,
    ): IntSize? {
        val streamPlan = runCatching {
            CameraStreamPlanner(getApplication()).plan(
                endpoint = endpoint,
                viewSize = viewSize,
                outputMaxMegapixels = settings.value.outputResolution.maximumMegapixels,
                emitDebugArtifacts = BuildConfig.FLAVOR == "dev",
            )
        }.getOrElse {
            _state.value = CaptureUiState.Error(it.message ?: "No se pudo planificar la sesión RAW.")
            return null
        }
        surfaceTexture.setDefaultBufferSize(streamPlan.previewSize.width, streamPlan.previewSize.height)
        val surface = Surface(surfaceTexture)
        previewSurface = surface
        val activeController = RawCameraController(getApplication(), endpoint)
        rawController = activeController
        cameraJob = viewModelScope.launch {
            runCatching {
                activeController.open(
                    previewSurface = surface,
                    viewSize = viewSize,
                    outputMaxMegapixels = settings.value.outputResolution.maximumMegapixels,
                    emitDebugArtifacts = BuildConfig.FLAVOR == "dev",
                )
            }.onSuccess { opened ->
                _state.value = CaptureUiState.Ready(
                    endpoint = endpoint,
                    frontEndpoint = endpointsByFacing[LensFacing.FRONT],
                    backEndpoint = endpointsByFacing[LensFacing.BACK],
                    flashMode = resolvedPersistedFlashMode(endpoint),
                    aspectRatio = selectedAspectRatio,
                    opened = OpenedCameraInfo(
                        previewSize = opened.previewSize,
                        captureSize = opened.rawSize,
                        estimatedPeakBytes = opened.estimatedPeakBytes,
                        provenance = opened.provenance,
                    ),
                    previewGeneration = generation,
                    lastPhotoUri = ready.lastPhotoUri,
                    recentJobs = ready.recentJobs,
                )
            }.onFailure { failure ->
                if (failure !is CancellationException) {
                    closeCameraResources()
                    _state.value = CaptureUiState.Error(
                        failure.message ?: "La cámara rechazó preview + RAW.",
                    )
                }
            }
        }
        return streamPlan.previewSize
    }

    @SuppressLint("MissingPermission")
    private fun attachYuvPreview(
        ready: CaptureUiState.Ready,
        endpoint: CameraEndpoint,
        surfaceTexture: SurfaceTexture,
        viewSize: IntSize,
    ): IntSize? {
        val streamPlan = runCatching {
            YuvStreamPlanner(getApplication()).plan(
                endpoint = endpoint,
                viewSize = viewSize,
                outputMaxMegapixels = settings.value.outputResolution.maximumMegapixels,
                targetAspectRatio = ready.aspectRatio.sensorRatio,
            )
        }.getOrElse {
            _state.value = CaptureUiState.Error(
                it.message ?: "No se pudo planificar la sesión compatible YUV.",
            )
            return null
        }
        surfaceTexture.setDefaultBufferSize(streamPlan.previewSize.width, streamPlan.previewSize.height)
        val surface = Surface(surfaceTexture)
        previewSurface = surface
        val activeController = YuvCameraController(getApplication(), endpoint)
        yuvController = activeController
        cameraJob = viewModelScope.launch {
            runCatching {
                activeController.open(
                    previewSurface = surface,
                    viewSize = viewSize,
                    outputMaxMegapixels = settings.value.outputResolution.maximumMegapixels,
                    targetAspectRatio = ready.aspectRatio.sensorRatio,
                )
            }.onSuccess { opened ->
                _state.value = CaptureUiState.Ready(
                    endpoint = endpoint,
                    frontEndpoint = endpointsByFacing[LensFacing.FRONT],
                    backEndpoint = endpointsByFacing[LensFacing.BACK],
                    flashMode = resolvedPersistedFlashMode(endpoint),
                    aspectRatio = ready.aspectRatio,
                    opened = OpenedCameraInfo(
                        previewSize = opened.previewSize,
                        captureSize = opened.captureSize,
                        estimatedPeakBytes = opened.estimatedPeakBytes,
                        provenance = SourceProvenance.DEGRADED_YUV_OEM,
                    ),
                    previewGeneration = generation,
                    lastPhotoUri = ready.lastPhotoUri,
                    recentJobs = ready.recentJobs,
                )
            }.onFailure { failure ->
                if (failure !is CancellationException) {
                    closeCameraResources()
                    _state.value = CaptureUiState.Error(
                        failure.message ?: "La cámara rechazó preview + YUV.",
                    )
                }
            }
        }
        return streamPlan.previewSize
    }

    fun detachPreview(surfaceTexture: SurfaceTexture) {
        if (!previewAttachmentGuard.detach(surfaceTexture)) return
        closeCameraResources()
        val ready = _state.value as? CaptureUiState.Ready ?: return
        generation++
        _state.value = ready.copy(
            opened = null,
            previewGeneration = generation,
        )
    }

    fun onAppStopped() {
        forceRestoreScreenFlash()
        val endpoint = endpointsByFacing[activeLensFacing] ?: return
        val lastPhoto = (_state.value as? CaptureUiState.Ready)?.lastPhotoUri
        generation++
        closeCameraResources()
        _state.value = CaptureUiState.Ready(
            endpoint = endpoint,
            frontEndpoint = endpointsByFacing[LensFacing.FRONT],
            backEndpoint = endpointsByFacing[LensFacing.BACK],
            flashMode = resolvedPersistedFlashMode(endpoint),
            aspectRatio = selectedAspectRatio,
            previewGeneration = generation,
            lastPhotoUri = lastPhoto,
            recentJobs = jobTracker.snapshot(),
        )
    }

    fun forceRestoreScreenFlash() {
        lastScreenFlashRestoreResult = screenFlash.forceRestore()
    }

    fun capture(deviceRotationDegrees: Int): Boolean {
        val ready = _state.value as? CaptureUiState.Ready ?: return false
        if (ready.opened == null) {
            updateReady { it.copy(transientMessage = "La cámara todavía se está preparando") }
            return false
        }
        val captureId = CaptureIdGenerator.next()
        val requestedFlashMode = ready.flashMode
        val outputMirrored = ready.endpoint.lensFacing == LensFacing.FRONT &&
            settings.value.mirrorSavedSelfies
        val pendingRequest = CaptureRequestItem(
            captureId = captureId,
            requestedAtEpochMs = System.currentTimeMillis(),
            deviceRotationDegrees = deviceRotationDegrees,
            previewReferencePath = null,
            endpoint = ready.endpoint,
            lensFacing = ready.endpoint.lensFacing,
            flashMode = requestedFlashMode,
            outputMirrored = outputMirrored,
            outputMaxMegapixels = settings.value.outputResolution.maximumMegapixels,
            jpegQuality = settings.value.jpegQualityPreset.quality,
            queueSequence = -1,
        )
        if (!jobTracker.enqueue(pendingRequest)) {
            updateReady { it.copy(transientMessage = "Espera a que termine alguna captura") }
            return false
        }
        val request = pendingRequest.copy(queueSequence = captureSequence.getAndIncrement())
        refreshJobs()
        viewModelScope.launch {
            try {
                catalog.upsert(
                    CaptureCatalogEntry(
                        captureId = captureId,
                        mediaStoreUri = null,
                        createdAtEpochMs = request.requestedAtEpochMs,
                        provenance = ready.opened.provenance,
                        previewReferencePath = null,
                        status = CatalogCaptureStatus.QUEUED,
                        lensFacing = request.lensFacing,
                        flashModeRequested = request.flashMode,
                        flashSource = com.crudocam.core.FlashCapturePolicy.resolve(
                            request.flashMode,
                            request.endpoint.flashCapability,
                            request.lensFacing,
                        ).source,
                        outputMirrored = request.outputMirrored,
                    ),
                )
                payloadSlots.withPermit {
                    jobTracker.transition(captureId, CaptureJobStatus.ACQUIRING)
                    refreshJobs()
                    catalog.updateStatus(captureId, CatalogCaptureStatus.ACQUIRING)
                    when (request.endpoint.captureMode) {
                        CaptureMode.DEGRADED_YUV -> {
                            val activeController = checkNotNull(yuvController) {
                                "La sesión YUV ya no está disponible"
                            }
                            performYuvCapture(
                                activeController,
                                ready,
                                request,
                            )
                        }
                        CaptureMode.OFFICIAL_RAW,
                        CaptureMode.EXPERIMENTAL_RAW,
                        -> {
                            val activeController = checkNotNull(rawController) {
                                "La sesión RAW ya no está disponible"
                            }
                            performRawCapture(
                                activeController,
                                ready,
                                request,
                            )
                        }
                    }
                }
            } catch (failure: Throwable) {
                if (failure is CancellationException) cancelJob(captureId, failure)
                else failJob(captureId, failure)
            } finally {
                acquisitionGate.abandon(request.queueSequence)
            }
        }
        return true
    }

    fun switchCamera(): Boolean {
        val ready = _state.value as? CaptureUiState.Ready ?: return false
        if (jobTracker.blocksCameraSwitch) {
            updateReady { it.copy(transientMessage = "Espera a que termine la captura actual") }
            return false
        }
        val targetFacing = if (ready.endpoint.lensFacing == LensFacing.BACK) {
            LensFacing.FRONT
        } else {
            LensFacing.BACK
        }
        val endpoint = endpointsByFacing[targetFacing] ?: return false
        val lastPhoto = ready.lastPhotoUri
        generation++
        closeCameraResources()
        activeLensFacing = targetFacing
        reportCamera = null
        _state.value = CaptureUiState.Ready(
            endpoint = endpoint,
            frontEndpoint = endpointsByFacing[LensFacing.FRONT],
            backEndpoint = endpointsByFacing[LensFacing.BACK],
            flashMode = resolvedPersistedFlashMode(endpoint),
            aspectRatio = selectedAspectRatio,
            previewGeneration = generation,
            lastPhotoUri = lastPhoto,
            recentJobs = jobTracker.snapshot(),
            transientMessage = "Cambiando cámara…",
        )
        return true
    }

    fun cycleFlashMode() {
        val ready = _state.value as? CaptureUiState.Ready ?: return
        val modes = supportedFlashModes(ready.endpoint)
        if (modes.size <= 1) {
            updateReady { it.copy(transientMessage = "El flash no está disponible en esta cámara") }
            return
        }
        val index = modes.indexOf(ready.flashMode).takeIf { it >= 0 } ?: 0
        val next = modes[(index + 1) % modes.size]
        val message = when (next) {
            UserFlashMode.OFF -> "Flash apagado"
            UserFlashMode.AUTO -> "Flash automático"
            UserFlashMode.ON -> "Flash encendido"
            UserFlashMode.SCREEN -> "Flash de pantalla"
        }
        updateReady { it.copy(flashMode = next, transientMessage = message) }
        updateSettings { current ->
            if (ready.endpoint.lensFacing == LensFacing.FRONT) {
                current.copy(frontFlashMode = next)
            } else {
                current.copy(backFlashMode = next)
            }
        }
    }

    private fun supportedFlashModes(endpoint: CameraEndpoint): List<UserFlashMode> {
        val capability = endpoint.flashCapability
        if (capability.hardwareAvailable) {
            return buildList {
                add(UserFlashMode.OFF)
                if (capability.autoAeSupported) add(UserFlashMode.AUTO)
                if (
                    capability.alwaysAeSupported ||
                    capability.flashModeSupported && capability.aePrecaptureTriggerSupported
                ) {
                    add(UserFlashMode.ON)
                }
            }
        }
        return if (endpoint.lensFacing == LensFacing.FRONT) {
            listOf(UserFlashMode.OFF, UserFlashMode.SCREEN)
        } else {
            listOf(UserFlashMode.OFF)
        }
    }

    private fun resolvedPersistedFlashMode(endpoint: CameraEndpoint): UserFlashMode {
        val saved = if (endpoint.lensFacing == LensFacing.FRONT) {
            settings.value.frontFlashMode
        } else {
            settings.value.backFlashMode
        }
        return saved.takeIf { it in supportedFlashModes(endpoint) } ?: UserFlashMode.OFF
    }

    private fun updateReady(transform: (CaptureUiState.Ready) -> CaptureUiState.Ready) {
        val ready = _state.value as? CaptureUiState.Ready ?: return
        _state.value = transform(ready)
    }

    private fun refreshJobs() {
        updateReady { it.copy(recentJobs = jobTracker.snapshot()) }
    }

    private suspend fun failJob(captureId: String, failure: Throwable) {
        val message = failure.message ?: failure::class.java.simpleName
        jobTracker.fail(captureId, message)
        catalog.fail(captureId, message)
        refreshJobs()
        updateReady { it.copy(transientMessage = "Una fotografía no pudo procesarse") }
    }

    private suspend fun cancelJob(captureId: String, cancellation: CancellationException) {
        withContext(NonCancellable) {
            val reason = cancellation.message ?: "Captura cancelada por lifecycle"
            jobTracker.cancel(captureId, reason)
            catalog.cancel(captureId, reason)
            refreshJobs()
        }
    }

    fun clearTransientMessage() {
        updateReady { it.copy(transientMessage = null) }
    }

    fun updateSettings(transform: (UserSettings) -> UserSettings) {
        viewModelScope.launch { settingsRepository.update(transform) }
    }

    fun restoreSettings() {
        viewModelScope.launch { settingsRepository.restoreDefaults() }
    }

    fun resetEducationNotices() {
        viewModelScope.launch { settingsRepository.resetEducationNotices() }
    }

    fun acknowledgeIspNotice() {
        updateSettings { it.copy(ispNoticeAcknowledged = true) }
    }

    suspend fun previewStorageStats(): PreviewStorageStats = withContext(Dispatchers.IO) {
        PreviewStorageStats(previewReferences.count(), previewReferences.totalBytes())
    }

    suspend fun deleteAllPreviewReferences(): Int {
        val deleted = withContext(Dispatchers.IO) { previewReferences.deleteAll() }
        catalog.clearPreviewReferences()
        return deleted.size
    }

    suspend fun cleanupExpiredPreviews(value: UserSettings = settings.value): Int {
        val days = value.previewReferenceRetention.days ?: return 0
        val cutoff = System.currentTimeMillis() - days * 24L * 60L * 60L * 1_000L
        val deleted = withContext(Dispatchers.IO) {
            previewReferences.cleanupOlderThan(cutoff)
        }
        if (deleted.isNotEmpty()) catalog.clearPreviewReferences(deleted)
        return deleted.size
    }

    suspend fun galleryPhotos(): List<GalleryPhoto> {
        cleanupExpiredPreviews()
        return gallery.photos()
    }

    suspend fun deletePhoto(photo: GalleryPhoto): Boolean = gallery.delete(photo).also {
        if (it) {
            val latest = withContext(Dispatchers.IO) { mediaStore.latestJpeg() }
            updateReady { ready -> ready.copy(lastPhotoUri = latest) }
        }
    }

    suspend fun diagnosticText(): String {
        val ready = _state.value as? CaptureUiState.Ready
        val entries = catalog.entries()
        val photos = gallery.photos()
        val activeSettings = settings.value
        return buildString {
            appendLine("CrudoCam diagnostics")
            appendLine("flavor=${BuildConfig.FLAVOR}")
            appendLine("logicalCameraId=${ready?.endpoint?.logicalCameraId}")
            appendLine("physicalCameraId=${ready?.endpoint?.physicalCameraId}")
            appendLine("lensFacing=${ready?.endpoint?.lensFacing}")
            appendLine("backEndpoint=${endpointsByFacing[LensFacing.BACK]}")
            appendLine("frontEndpoint=${endpointsByFacing[LensFacing.FRONT]}")
            appendLine("captureMode=${ready?.endpoint?.captureMode}")
            appendLine("userFlashMode=${ready?.flashMode}")
            appendLine("flashCapability=${ready?.endpoint?.flashCapability}")
            appendLine("screenFlash=${screenFlash.state.value}")
            appendLine("screenFlashRestore=$lastScreenFlashRestoreResult")
            appendLine("lastPipeline=$lastPipelineSummary")
            appendLine("provenance=${ready?.opened?.provenance}")
            appendLine("previewSize=${ready?.opened?.previewSize}")
            appendLine("captureSize=${ready?.opened?.captureSize}")
            appendLine("estimatedPeakBytes=${ready?.opened?.estimatedPeakBytes}")
            appendLine("activeJobs=${jobTracker.activeCount}")
            appendLine("acquiring=${jobTracker.acquiringCount}")
            appendLine("processing=${jobTracker.processingCount}")
            appendLine("payloadSlots=2")
            appendLine("catalogEntries=${entries.size}")
            appendLine("mediaStorePhotos=${photos.size}")
            appendLine("previewReferences=${previewReferences.count()}")
            appendLine("setting.grid=${activeSettings.gridMode}")
            appendLine("setting.level=${activeSettings.showLevel}")
            appendLine("setting.outputMaxMp=${activeSettings.outputResolution.maximumMegapixels}")
            appendLine("setting.jpegQuality=${activeSettings.jpegQualityPreset.quality}")
            appendLine("setting.savePreview=${activeSettings.savePreviewReference}")
            appendLine("setting.previewRetentionDays=${activeSettings.previewReferenceRetention.days}")
            appendLine("setting.geotagging=${activeSettings.geotaggingEnabled}")
            appendLine("setting.mirrorSavedSelfies=${activeSettings.mirrorSavedSelfies}")
            entries.lastOrNull()?.let {
                appendLine(
                    "lastCapture=${it.captureId},facing=${it.lensFacing}," +
                        "flash=${it.flashModeRequested}/${it.flashSource}/${it.flashFired}," +
                        "mirrored=${it.outputMirrored}",
                )
            }
            jobTracker.snapshot().takeLast(8).forEach {
                appendLine("job=${it.captureId},${it.status},${it.error.orEmpty()}")
            }
            performanceHistory.summaryLines().forEach(::appendLine)
        }
    }

    suspend fun reconcileCatalog(): Int = gallery.reconcileCatalog()

    private suspend fun performRawCapture(
        rawController: RawCameraController,
        ready: CaptureUiState.Ready,
        request: CaptureRequestItem,
    ) {
        val captureId = request.captureId
        val isDev = BuildConfig.FLAVOR == "dev"
        var dngPending: PendingMediaOutput? = null
        var captured: CapturedRaw? = null
        val orchestrationTimings = mutableListOf<StageTiming>()
        val heapBeforeCapture = heapUsed()
        var heapAfterPayloadCopy = heapBeforeCapture
        val heapRunning = AtomicBoolean(true)
        val heapPeak = AtomicLong(heapUsed())
        val heapMonitor = viewModelScope.launch(Dispatchers.IO) {
            while (heapRunning.get()) {
                heapPeak.accumulateAndGet(heapUsed(), ::maxOf)
                delay(25)
            }
        }
        try {
            if (
                isDev &&
                ready.opened?.provenance == SourceProvenance.OFFICIAL_RAW_SENSOR
            ) {
                dngPending = withContext(Dispatchers.IO) { debugBundles.openDng(captureId) }
            }
            captured = acquisitionGate.withTurn(request.queueSequence) {
                orchestrationTimings += StageTiming(
                    "queue_wait",
                    (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
                )
                val screenToken = if (request.flashMode == UserFlashMode.SCREEN) {
                    val enableStart = System.nanoTime()
                    screenFlash.illuminate().also {
                        orchestrationTimings += StageTiming(
                            "screen_flash_ui_enable",
                            (System.nanoTime() - enableStart) / 1_000_000.0,
                        )
                    }
                } else null
                try {
                    rawController.capture(
                        captureId = captureId,
                        deviceRotationDegrees = request.deviceRotationDegrees,
                        flashMode = request.flashMode,
                        outputMirrored = request.outputMirrored,
                        dngOutput = dngPending?.outputStream,
                    )
                } finally {
                    if (screenToken != null) {
                        val restore = screenFlash.restore(screenToken)
                        lastScreenFlashRestoreResult = restore
                        restore.warning?.let { warning ->
                            android.util.Log.w("CrudoCam", warning)
                        }
                    }
                }
            }
            heapAfterPayloadCopy = heapUsed()
            orchestrationTimings += StageTiming(
                "total_touch_to_acquired",
                (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
            )
            _captureAcquired.tryEmit(Unit)
            dngPending?.let { withContext(Dispatchers.IO) { it.publish() } }

            jobTracker.transition(captureId, CaptureJobStatus.PROCESSING)
            catalog.updateStatus(captureId, CatalogCaptureStatus.PROCESSING)
            refreshJobs()
            val config = PipelineConfig(
                outputMaxMegapixels = request.outputMaxMegapixels,
                jpegQuality = request.jpegQuality,
                emitDebugArtifacts = isDev,
            )
            val pipelineOutput = withContext(processingDispatcher) {
                rawPipeline.process(captured.plane, captured.metadata, config)
            }
            lastPipelineSummary =
                "${pipelineOutput.implementation},bands=${pipelineOutput.workerBands}," +
                "gamma=${pipelineOutput.gammaStrategy}," +
                "allocated~=${pipelineOutput.allocationEstimateBytes}," +
                "buffers=${pipelineOutput.fullFrameBuffersAllocated}," +
                "sha=${pipelineOutput.rgbSha256}"
            val jpeg = withContext(processingDispatcher) {
                RgbJpegEncoder.encode(pipelineOutput, config.jpegQuality)
            }
            orchestrationTimings += StageTiming(
                "total_touch_to_jpeg",
                (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
            )
            jobTracker.transition(captureId, CaptureJobStatus.SAVING)
            catalog.updateStatus(captureId, CatalogCaptureStatus.SAVING)
            refreshJobs()
            val saveStart = System.nanoTime()
            val jpegUri = mediaStore.saveJpeg(
                captureId = captureId,
                jpeg = jpeg,
                rawSha256 = captured.plane.sha256,
                metadata = captured.metadata,
                coordinates = captureCoordinatesOrNull(),
            )
            val saveTiming = StageTiming(
                "mediastore_save",
                (System.nanoTime() - saveStart) / 1_000_000.0,
            )
            heapPeak.accumulateAndGet(heapUsed(), ::maxOf)

            orchestrationTimings += StageTiming(
                "total_touch_to_mediastore",
                (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
            )
            val allTimings =
                orchestrationTimings + captured.timings + pipelineOutput.timings + jpeg.timing + saveTiming
            val warnings = pipelineOutput.warnings.toMutableList()
            if (isDev) {
                pipelineOutput.debugPgm16?.let {
                    saveDiagnosticOrWarn("PGM16", warnings) {
                        debugBundles.savePgm(captureId, it)
                    }
                }
                pipelineOutput.debugMosaic8?.let {
                    saveDiagnosticOrWarn("PNG Bayer", warnings) {
                        debugBundles.saveMosaicPng(
                            captureId = captureId,
                            grayscale = it,
                            width = captured.plane.crop.width,
                            height = captured.plane.crop.height,
                        )
                    }
                }
                val evidence = CaptureEvidence(
                    captureId = captureId,
                    captureMode = captured.metadata.captureMode,
                    rawSha256 = captured.plane.sha256,
                    rgbSha256 = pipelineOutput.rgbSha256,
                    jpegSha256 = jpeg.sha256,
                    dngUri = dngPending?.uri?.toString(),
                    jpegUri = jpegUri.toString(),
                    diagnosticsUri = null,
                    sensorTimestampNs = captured.plane.timestampNs,
                    resultTimestampNs = captured.metadata.sensorTimestampNs,
                    frameNumber = captured.metadata.frameNumber,
                    warnings = warnings,
                    timings = allTimings,
                    sourceProvenance = captured.metadata.provenance,
                )
                saveDiagnosticOrWarn("JSON RAW", warnings) {
                    debugBundles.saveDiagnostics(
                        captureId,
                        CaptureDiagnostics(
                            captureId = captureId,
                            manufacturer = Build.MANUFACTURER,
                            model = Build.MODEL,
                            buildFingerprint = Build.FINGERPRINT,
                            cameraVersion = reportCamera?.cameraVersion,
                            requestedAspectRatio = ready.aspectRatio.name,
                            rawWidth = captured.plane.size.width,
                            rawHeight = captured.plane.size.height,
                            rawRowStride = captured.plane.rowStride,
                            rawPixelStride = captured.plane.pixelStride,
                            rawByteOrder = captured.plane.byteOrder.name,
                            metadata = captured.metadata,
                            evidence = evidence,
                            memoryClassMb = getApplication<Application>()
                                .getSystemService(ActivityManager::class.java).memoryClass,
                            heapBeforeCaptureBytes = heapBeforeCapture,
                            heapAfterPayloadCopyBytes = heapAfterPayloadCopy,
                            heapPeakUsedBytes = heapPeak.get(),
                            heapMaximumBytes = Runtime.getRuntime().maxMemory(),
                            pipelineImplementation = pipelineOutput.implementation,
                            workerBands = pipelineOutput.workerBands,
                            gammaStrategy = pipelineOutput.gammaStrategy,
                            pipelineAllocationEstimateBytes =
                                pipelineOutput.allocationEstimateBytes,
                            fullFrameBuffersAllocated =
                                pipelineOutput.fullFrameBuffersAllocated,
                            demosaicPixelCount = pipelineOutput.demosaicPixelCount,
                        ),
                    )
                }
            }
            catalog.complete(
                captureId,
                jpegUri.toString(),
                pipelineOutput.width,
                pipelineOutput.height,
                captured.metadata.flashFired,
            )
            if (isDev) {
                performanceHistory.record(
                    CapturePerformanceSample(
                        format = captured.metadata.provenance.name,
                        facing = captured.metadata.lensFacing,
                        width = pipelineOutput.width,
                        height = pipelineOutput.height,
                        totalMs =
                            (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
                    ),
                )
            }
            jobTracker.transition(captureId, CaptureJobStatus.COMPLETED)
            updateReady {
                it.copy(lastPhotoUri = jpegUri, recentJobs = jobTracker.snapshot())
            }
        } catch (failure: Throwable) {
            dngPending?.let { pending ->
                if (captured == null) withContext(Dispatchers.IO) { pending.abort() }
            }
            if (isDev) {
                runCatching {
                    debugBundles.saveFailure(
                        captureId,
                        CaptureFailureDiagnostics(
                            captureId = captureId,
                            stage = jobTracker.snapshot()
                                .firstOrNull { it.captureId == captureId }
                                ?.status?.name ?: "capture",
                            errorType = failure::class.java.name,
                            message = failure.message ?: "Unknown failure",
                            rawSha256 = captured?.plane?.sha256,
                            metadata = captured?.metadata,
                        ),
                    )
                }
            }
            if (failure is CancellationException) cancelJob(captureId, failure)
            else failJob(captureId, failure)
        } finally {
            heapRunning.set(false)
            heapMonitor.cancel()
        }
    }

    private suspend fun performYuvCapture(
        activeController: YuvCameraController,
        ready: CaptureUiState.Ready,
        request: CaptureRequestItem,
    ) {
        val captureId = request.captureId
        val isDev = BuildConfig.FLAVOR == "dev"
        var captured: CapturedYuv? = null
        val orchestrationTimings = mutableListOf<StageTiming>()
        val heapBeforeCapture = heapUsed()
        var heapAfterPayloadCopy = heapBeforeCapture
        val heapRunning = AtomicBoolean(true)
        val heapPeak = AtomicLong(heapUsed())
        val heapMonitor = viewModelScope.launch(Dispatchers.IO) {
            while (heapRunning.get()) {
                heapPeak.accumulateAndGet(heapUsed(), ::maxOf)
                delay(25)
            }
        }
        try {
            captured = acquisitionGate.withTurn(request.queueSequence) {
                orchestrationTimings += StageTiming(
                    "queue_wait",
                    (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
                )
                val screenToken = if (request.flashMode == UserFlashMode.SCREEN) {
                    val enableStart = System.nanoTime()
                    screenFlash.illuminate().also {
                        orchestrationTimings += StageTiming(
                            "screen_flash_ui_enable",
                            (System.nanoTime() - enableStart) / 1_000_000.0,
                        )
                    }
                } else null
                try {
                    activeController.capture(
                        captureId = captureId,
                        deviceRotationDegrees = request.deviceRotationDegrees,
                        flashMode = request.flashMode,
                        outputMirrored = request.outputMirrored,
                    )
                } finally {
                    if (screenToken != null) {
                        val restore = screenFlash.restore(screenToken)
                        lastScreenFlashRestoreResult = restore
                        restore.warning?.let { warning ->
                            android.util.Log.w("CrudoCam", warning)
                        }
                    }
                }
            }
            heapAfterPayloadCopy = heapUsed()
            orchestrationTimings += StageTiming(
                "total_touch_to_acquired",
                (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
            )
            _captureAcquired.tryEmit(Unit)
            jobTracker.transition(captureId, CaptureJobStatus.PROCESSING)
            catalog.updateStatus(captureId, CatalogCaptureStatus.PROCESSING)
            refreshJobs()
            val pipelineOutput = withContext(processingDispatcher) {
                yuvPipeline.process(
                    frame = captured.frame,
                    sensorOrientationDegrees = captured.metadata.sensorOrientationDegrees,
                    deviceRotationDegrees = request.deviceRotationDegrees,
                    lensFacing = request.lensFacing,
                    outputMirrored = request.outputMirrored,
                )
            }
            lastPipelineSummary =
                "${pipelineOutput.implementation},bands=${pipelineOutput.workerBands}," +
                "allocated~=${pipelineOutput.allocationEstimateBytes}," +
                "buffers=${pipelineOutput.fullFrameBuffersAllocated}," +
                "sha=${pipelineOutput.rgbSha256}"
            val jpeg = withContext(processingDispatcher) {
                RgbJpegEncoder.encode(pipelineOutput, request.jpegQuality)
            }
            orchestrationTimings += StageTiming(
                "total_touch_to_jpeg",
                (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
            )
            jobTracker.transition(captureId, CaptureJobStatus.SAVING)
            catalog.updateStatus(captureId, CatalogCaptureStatus.SAVING)
            refreshJobs()
            val saveStart = System.nanoTime()
            val jpegUri = mediaStore.saveYuvJpeg(
                captureId = captureId,
                jpeg = jpeg,
                sourceSha256 = captured.frame.sha256,
                metadata = captured.metadata,
                coordinates = captureCoordinatesOrNull(),
            )
            val saveTiming = StageTiming(
                "mediastore_save",
                (System.nanoTime() - saveStart) / 1_000_000.0,
            )
            heapPeak.accumulateAndGet(heapUsed(), ::maxOf)
            orchestrationTimings += StageTiming(
                "total_touch_to_mediastore",
                (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
            )
            val allTimings =
                orchestrationTimings + captured.timings + pipelineOutput.timings + jpeg.timing + saveTiming
            val warnings = pipelineOutput.warnings.toMutableList()
            if (isDev) {
                saveDiagnosticOrWarn("JSON YUV", warnings) {
                    debugBundles.saveYuvDiagnostics(
                        captureId,
                        YuvCaptureDiagnostics(
                            captureId = captureId,
                            manufacturer = Build.MANUFACTURER,
                            model = Build.MODEL,
                            buildFingerprint = Build.FINGERPRINT,
                            cameraVersion = reportCamera?.cameraVersion,
                            requestedAspectRatio = ready.aspectRatio.name,
                            width = captured.frame.size.width,
                            height = captured.frame.size.height,
                            cropLeft = captured.frame.crop.left,
                            cropTop = captured.frame.crop.top,
                            cropRight = captured.frame.crop.right,
                            cropBottom = captured.frame.crop.bottom,
                            yRowStride = captured.frame.y.rowStride,
                            yPixelStride = captured.frame.y.pixelStride,
                            uRowStride = captured.frame.u.rowStride,
                            uPixelStride = captured.frame.u.pixelStride,
                            vRowStride = captured.frame.v.rowStride,
                            vPixelStride = captured.frame.v.pixelStride,
                            metadata = captured.metadata,
                            sourceSha256 = captured.frame.sha256,
                            rgbSha256 = pipelineOutput.rgbSha256,
                            jpegSha256 = jpeg.sha256,
                            jpegUri = jpegUri.toString(),
                            warnings = warnings,
                            timings = allTimings,
                            memoryClassMb = getApplication<Application>()
                                .getSystemService(ActivityManager::class.java).memoryClass,
                            heapBeforeCaptureBytes = heapBeforeCapture,
                            heapAfterPayloadCopyBytes = heapAfterPayloadCopy,
                            heapPeakUsedBytes = heapPeak.get(),
                            heapMaximumBytes = Runtime.getRuntime().maxMemory(),
                            pipelineImplementation = pipelineOutput.implementation,
                            workerBands = pipelineOutput.workerBands,
                            pipelineAllocationEstimateBytes =
                                pipelineOutput.allocationEstimateBytes,
                            fullFrameBuffersAllocated =
                                pipelineOutput.fullFrameBuffersAllocated,
                        ),
                    )
                }
            }
            catalog.complete(
                captureId,
                jpegUri.toString(),
                pipelineOutput.width,
                pipelineOutput.height,
                captured.metadata.flashFired,
            )
            if (isDev) {
                performanceHistory.record(
                    CapturePerformanceSample(
                        format = captured.metadata.provenance.name,
                        facing = captured.metadata.lensFacing,
                        width = pipelineOutput.width,
                        height = pipelineOutput.height,
                        totalMs =
                            (System.currentTimeMillis() - request.requestedAtEpochMs).toDouble(),
                    ),
                )
            }
            jobTracker.transition(captureId, CaptureJobStatus.COMPLETED)
            updateReady {
                it.copy(lastPhotoUri = jpegUri, recentJobs = jobTracker.snapshot())
            }
        } catch (failure: Throwable) {
            if (isDev) {
                runCatching {
                    debugBundles.saveYuvFailure(
                        captureId,
                        YuvCaptureFailureDiagnostics(
                            captureId = captureId,
                            stage = jobTracker.snapshot()
                                .firstOrNull { it.captureId == captureId }
                                ?.status?.name ?: "capture",
                            errorType = failure::class.java.name,
                            message = failure.message ?: "Unknown failure",
                            sourceSha256 = captured?.frame?.sha256,
                            metadata = captured?.metadata,
                        ),
                    )
                }
            }
            if (failure is CancellationException) cancelJob(captureId, failure)
            else failJob(captureId, failure)
        } finally {
            heapRunning.set(false)
            heapMonitor.cancel()
        }
    }

    override fun onCleared() {
        forceRestoreScreenFlash()
        closeCameraResources()
    }

    private fun closeCameraResources() {
        previewAttachmentGuard.clear()
        cameraJob?.cancel()
        cameraJob = null
        rawController?.close()
        rawController = null
        yuvController?.close()
        yuvController = null
        previewSurface?.release()
        previewSurface = null
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(getApplication(), Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private suspend fun captureCoordinatesOrNull(): CaptureCoordinates? = withContext(Dispatchers.IO) {
        if (!settings.value.geotaggingEnabled) return@withContext null
        val application = getApplication<Application>()
        val fineGranted = ContextCompat.checkSelfPermission(
            application,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            application,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted && !coarseGranted) return@withContext null
        val manager = application.getSystemService(LocationManager::class.java)
        val newest = manager.getProviders(true)
            .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
            ?: return@withContext null
        CaptureCoordinates(newest.latitude, newest.longitude)
    }

    private fun heapUsed(): Long =
        Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()

    private suspend fun saveDiagnosticOrWarn(
        artifact: String,
        warnings: MutableList<String>,
        save: suspend () -> Unit,
    ) {
        try {
            save()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            warnings += "La foto se guardó, pero falló la evidencia $artifact: " +
                (failure.message ?: failure::class.java.simpleName)
        }
    }

    class Factory(
        private val application: Application,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            CrudoCamViewModel(application) as T
    }
}

internal fun shouldStartCapabilityScan(
    granted: Boolean,
    state: CaptureUiState,
): Boolean = granted && state == CaptureUiState.PermissionRequired
