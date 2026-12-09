package com.crudocam.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.media.MediaActionSound
import android.view.KeyEvent
import android.view.HapticFeedbackConstants
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.crudocam.storage.GalleryPhoto
import com.crudocam.app.settings.SettingsDefaults
import com.crudocam.app.settings.SettingsScreen
import com.crudocam.app.settings.UserSettings

class MainActivity : ComponentActivity() {
    private var physicalRotationDegrees = 0
    private lateinit var orientationListener: OrientationEventListener
    private var cameraDestinationActive = true
    private var previewTextureView: TextureView? = null
    private var cameraModel: CrudoCamViewModel? = null
    private var currentSettings: UserSettings = SettingsDefaults.value

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        physicalRotationDegrees = rotationDegrees(windowManager.defaultDisplay.rotation)
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                physicalRotationDegrees = DeviceOrientationResolver.resolve(
                    physicalAngleDegrees = orientation,
                    previousRotationDegrees = physicalRotationDegrees,
                )
            }
        }
        enableEdgeToEdge()
        setContent {
            val model: CrudoCamViewModel = viewModel(
                factory = CrudoCamViewModel.Factory(application),
            )
            cameraModel = model
            CrudoCamTheme {
                CrudoCamApp(
                    model = model,
                    rotationDegrees = { physicalRotationDegrees },
                    onDestinationChanged = { cameraDestinationActive = it },
                    onPreviewView = { previewTextureView = it },
                    onSettingsChanged = { currentSettings = it },
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val volumeShutter = keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (
            cameraDestinationActive &&
            volumeShutter &&
            event.repeatCount == 0
        ) {
            if (!currentSettings.volumeButtonsShutter) return super.onKeyDown(keyCode, event)
            if (currentSettings.hapticFeedback) {
                previewTextureView?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            cameraModel?.capture(
                physicalRotationDegrees,
            )
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val volumeShutter = keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        return if (
            cameraDestinationActive &&
            volumeShutter &&
            currentSettings.volumeButtonsShutter
        ) {
            true
        } else {
            super.onKeyUp(keyCode, event)
        }
    }

    override fun onResume() {
        super.onResume()
        if (orientationListener.canDetectOrientation()) orientationListener.enable()
    }

    override fun onPause() {
        orientationListener.disable()
        cameraModel?.forceRestoreScreenFlash()
        super.onPause()
    }
}

internal sealed interface AppDestination {
    data object Camera : AppDestination
    data object Gallery : AppDestination
    data class Viewer(val photo: GalleryPhoto) : AppDestination
    data object Diagnostics : AppDestination
    data class Settings(val returnTo: SettingsReturn) : AppDestination
}

internal enum class SettingsReturn { CAMERA, GALLERY }

private val AppDestinationSaver = listSaver<AppDestination, String>(
    save = { encodeAppDestination(it) },
    restore = { decodeAppDestination(it) },
)

@Composable
private fun CrudoCamApp(
    model: CrudoCamViewModel,
    rotationDegrees: () -> Int,
    onDestinationChanged: (Boolean) -> Unit,
    onPreviewView: (TextureView?) -> Unit,
    onSettingsChanged: (UserSettings) -> Unit,
) {
    var destination: AppDestination by rememberSaveable(stateSaver = AppDestinationSaver) {
        mutableStateOf(AppDestination.Camera)
    }
    val state = model.state.collectAsStateWithLifecycle().value
    val settings = model.settings.collectAsStateWithLifecycle().value
    val screenFlash = model.screenFlash.state.collectAsStateWithLifecycle().value
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
        model::onPermissionResult,
    )
    val context = androidx.compose.ui.platform.LocalContext.current
    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    val shutterPlayer = remember {
        MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }
    }

    LaunchedEffect(Unit) { model.onPermissionResult(granted) }
    LaunchedEffect(model, settings.shutterSound) {
        model.captureAcquired.collect {
            if (settings.shutterSound) shutterPlayer.play(MediaActionSound.SHUTTER_CLICK)
        }
    }
    DisposableEffect(shutterPlayer) {
        onDispose { shutterPlayer.release() }
    }
    LaunchedEffect(destination) { onDestinationChanged(destination == AppDestination.Camera) }
    LaunchedEffect(settings) { onSettingsChanged(settings) }
    DisposableEffect(destination, settings.keepScreenOn) {
        val keepAwake = destination == AppDestination.Camera && settings.keepScreenOn
        if (keepAwake) {
            context.findActivity()?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            context.findActivity()?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            context.findActivity()?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    DisposableEffect(screenFlash.requestId, screenFlash.active) {
        val window = context.findActivity()?.window
        if (screenFlash.active && window != null) {
            val previousBrightness = window.attributes.screenBrightness
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            val previousLightStatus = insetsController.isAppearanceLightStatusBars
            val previousLightNavigation = insetsController.isAppearanceLightNavigationBars
            window.attributes = window.attributes.apply { screenBrightness = 1f }
            insetsController.isAppearanceLightStatusBars = true
            insetsController.isAppearanceLightNavigationBars = true
            onDispose {
                window.attributes = window.attributes.apply {
                    screenBrightness = previousBrightness
                }
                insetsController.isAppearanceLightStatusBars = previousLightStatus
                insetsController.isAppearanceLightNavigationBars = previousLightNavigation
            }
        } else {
            onDispose {}
        }
    }
    LaunchedEffect(screenFlash.requestId, screenFlash.active) {
        if (screenFlash.requestId != 0L) {
            withFrameNanos { }
            withFrameNanos { }
            model.screenFlash.acknowledge(screenFlash.requestId, screenFlash.active)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            onDestinationChanged(false)
            onPreviewView(null)
        }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) model.onAppStopped()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = destination != AppDestination.Camera) {
        destination = when (val currentDestination = destination) {
            is AppDestination.Viewer -> AppDestination.Gallery
            AppDestination.Diagnostics -> AppDestination.Camera
            AppDestination.Gallery -> AppDestination.Camera
            is AppDestination.Settings -> {
                if (currentDestination.returnTo == SettingsReturn.GALLERY) {
                    AppDestination.Gallery
                } else {
                    AppDestination.Camera
                }
            }
            AppDestination.Camera -> AppDestination.Camera
        }
    }

    when (val current = destination) {
        AppDestination.Camera -> CameraScreen(
            state = state,
            onPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
            onAttachPreview = model::attachPreview,
            onDetachPreview = model::detachPreview,
            onPreviewView = onPreviewView,
            onShutter = { model.capture(rotationDegrees()) },
            settings = settings,
            onOpenSettings = {
                destination = AppDestination.Settings(SettingsReturn.CAMERA)
            },
            onAcknowledgeIspNotice = model::acknowledgeIspNotice,
            onOpenGallery = { destination = AppDestination.Gallery },
            onOpenDiagnostics = {
                if (BuildConfig.FLAVOR == "dev") destination = AppDestination.Diagnostics
            },
            onRetry = model::retry,
            onMessageShown = model::clearTransientMessage,
            onSwitchCamera = model::switchCamera,
            onCycleFlash = model::cycleFlashMode,
            screenFlashActive = screenFlash.active,
        )
        AppDestination.Gallery -> GalleryScreen(
            loadPhotos = model::galleryPhotos,
            refreshKey = (state as? CaptureUiState.Ready)?.lastPhotoUri?.toString(),
            settings = settings,
            onBack = { destination = AppDestination.Camera },
            onPhoto = { destination = AppDestination.Viewer(it) },
            onOpenSettings = {
                destination = AppDestination.Settings(SettingsReturn.GALLERY)
            },
        )
        is AppDestination.Viewer -> PhotoViewerScreen(
            initialPhoto = current.photo,
            loadPhotos = model::galleryPhotos,
            settings = settings,
            onBack = { destination = AppDestination.Gallery },
            onDelete = model::deletePhoto,
        )
        AppDestination.Diagnostics -> DiagnosticsScreen(
            loadText = model::diagnosticText,
            onReconcile = model::reconcileCatalog,
            onBack = { destination = AppDestination.Camera },
        )
        is AppDestination.Settings -> SettingsScreen(
            settings = settings,
            captureFormat = (state as? CaptureUiState.Ready)?.opened?.provenance
                ?.settingsFormatLabel() ?: "Sin sesión activa",
            loadPreviewStats = model::previewStorageStats,
            onUpdate = model::updateSettings,
            onRestoreDefaults = model::restoreSettings,
            onResetEducation = model::resetEducationNotices,
            onDeletePreviews = model::deleteAllPreviewReferences,
            onBack = {
                destination = if (current.returnTo == SettingsReturn.GALLERY) {
                    AppDestination.Gallery
                } else {
                    AppDestination.Camera
                }
            },
        )
    }
}

internal fun encodeAppDestination(destination: AppDestination): List<String> = when (destination) {
    AppDestination.Camera -> listOf("camera")
    AppDestination.Gallery -> listOf("gallery")
    AppDestination.Diagnostics -> listOf("diagnostics")
    is AppDestination.Settings -> listOf("settings", destination.returnTo.name)
    is AppDestination.Viewer -> with(destination.photo) {
        listOf(
            "viewer",
            id.toString(),
            uri.toString(),
            displayName,
            createdAtEpochSeconds.toString(),
            width?.toString().orEmpty(),
            height?.toString().orEmpty(),
            sizeBytes?.toString().orEmpty(),
            mimeType,
            provenance?.name.orEmpty(),
            captureId.orEmpty(),
            previewReferencePath.orEmpty(),
        )
    }
}

internal fun decodeAppDestination(values: List<String>): AppDestination = when (values.firstOrNull()) {
    "gallery" -> AppDestination.Gallery
    "diagnostics" -> AppDestination.Diagnostics
    "settings" -> AppDestination.Settings(
        values.getOrNull(1)
            ?.let { runCatching { SettingsReturn.valueOf(it) }.getOrNull() }
            ?: SettingsReturn.CAMERA,
    )
    "viewer" -> values.takeIf { it.size == 12 }?.let {
        AppDestination.Viewer(
            GalleryPhoto(
                id = it[1].toLongOrNull() ?: return@let AppDestination.Gallery,
                uri = it[2].toUri(),
                displayName = it[3],
                createdAtEpochSeconds = it[4].toLongOrNull() ?: 0L,
                width = it[5].toIntOrNull(),
                height = it[6].toIntOrNull(),
                sizeBytes = it[7].toLongOrNull(),
                mimeType = it[8],
                provenance = it[9].takeIf(String::isNotEmpty)?.let { name ->
                    runCatching { com.crudocam.core.SourceProvenance.valueOf(name) }.getOrNull()
                },
                captureId = it[10].takeIf(String::isNotEmpty),
                previewReferencePath = it[11].takeIf(String::isNotEmpty),
            ),
        )
    } ?: AppDestination.Gallery
    else -> AppDestination.Camera
}

private fun rotationDegrees(rotation: Int): Int = when (rotation) {
    Surface.ROTATION_90 -> 90
    Surface.ROTATION_180 -> 180
    Surface.ROTATION_270 -> 270
    else -> 0
}

private tailrec fun android.content.Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun com.crudocam.core.SourceProvenance.settingsFormatLabel(): String = when (this) {
    com.crudocam.core.SourceProvenance.OFFICIAL_RAW_SENSOR -> "RAW_SENSOR"
    com.crudocam.core.SourceProvenance.PACKED_RAW10 -> "RAW10"
    com.crudocam.core.SourceProvenance.PACKED_RAW12 -> "RAW12"
    com.crudocam.core.SourceProvenance.PACKED_RAW14 -> "RAW14"
    com.crudocam.core.SourceProvenance.EXPERIMENTAL_VENDOR_RAW -> "RAW"
    com.crudocam.core.SourceProvenance.DEGRADED_YUV_OEM -> "YUV/ISP"
}
