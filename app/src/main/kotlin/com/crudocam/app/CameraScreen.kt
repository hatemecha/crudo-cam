package com.crudocam.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.crudocam.app.settings.AnimationPreference
import com.crudocam.app.settings.GridMode
import com.crudocam.app.settings.UserSettings
import com.crudocam.core.CaptureMode
import com.crudocam.core.CameraOrientation
import com.crudocam.core.IntSize
import com.crudocam.core.LensFacing
import com.crudocam.core.UserFlashMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.atan2

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CameraScreen(
    state: CaptureUiState,
    onPermission: () -> Unit,
    onAttachPreview: (SurfaceTexture, Int, Int) -> IntSize?,
    onDetachPreview: (SurfaceTexture) -> Unit,
    onPreviewView: (TextureView?) -> Unit,
    onShutter: () -> Boolean,
    settings: UserSettings,
    onOpenSettings: () -> Unit,
    onAcknowledgeIspNotice: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onRetry: () -> Unit,
    onMessageShown: () -> Unit,
    onSwitchCamera: () -> Boolean,
    onCycleFlash: () -> Unit,
    screenFlashActive: Boolean,
) {
    val ready = state as? CaptureUiState.Ready
    var modeSheetVisible by remember { mutableStateOf(false) }
    var queueSheetVisible by remember { mutableStateOf(false) }
    var previewView by remember { mutableStateOf<TextureView?>(null) }
    val flashAlpha = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val layerPolicy = cameraLayerPolicy(ready != null, screenFlashActive)

    LaunchedEffect(ready?.transientMessage) {
        if (ready?.transientMessage != null) {
            delay(2_000)
            onMessageShown()
        }
    }
    DisposableEffect(previewView) {
        onPreviewView(previewView)
        onDispose { if (previewView != null) onPreviewView(null) }
    }

    Box(Modifier.fillMaxSize().background(Ink)) {
        if (ready != null && layerPolicy.composePreview) {
            CameraViewport(
                ready = ready,
                onAttach = onAttachPreview,
                onDetach = onDetachPreview,
                onView = { previewView = it },
                gridMode = settings.gridMode,
                showLevel = settings.showLevel,
                showOverlays = layerPolicy.showControlsAndGuides,
            )
        }
        if (ready != null && layerPolicy.showControlsAndGuides) {
            SettingsButton(
                large = settings.largeControls,
                onClick = onOpenSettings,
            )
            FlashButton(
                ready = ready,
                large = settings.largeControls,
                onClick = onCycleFlash,
            )
            CaptureModeBadge(
                ready = ready,
                onClick = { modeSheetVisible = true },
                onLongClick = onOpenDiagnostics,
            )
            CameraControlBar(
                ready = ready,
                settings = settings,
                onThumbnail = onOpenGallery,
                onQueue = { queueSheetVisible = true },
                onShutter = {
                    val accepted = onShutter()
                    if (accepted) {
                        if (settings.hapticFeedback) vibrateShutter(context)
                        scope.launch {
                            val reduced =
                                settings.animationPreference == AnimationPreference.REDUCE
                            flashAlpha.snapTo(if (reduced) 0.07f else 0.26f)
                            flashAlpha.animateTo(0f, tween(if (reduced) 70 else 150))
                        }
                    } else {
                        if (settings.hapticFeedback) vibrateRejected(context)
                    }
                },
                onSwitchCamera = onSwitchCamera,
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .alpha(flashAlpha.value)
                    .background(Color.White),
            )
            if (ready.opened == null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Charcoal.copy(alpha = 0.9f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(9.dp))
                    Text(stringResource(R.string.preparing_camera))
                }
            }
            ready.transientMessage?.let { message ->
                Text(
                    text = message,
                    color = Bone,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 132.dp)
                        .background(Charcoal.copy(alpha = 0.94f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        when (state) {
            CaptureUiState.PermissionRequired -> CenterPanel(
                title = "La cámara necesita permiso",
                body = "CrudoCam usa Camera2 y guarda las fotografías en el dispositivo.",
                action = "Dar permiso",
                onAction = onPermission,
            )
            CaptureUiState.Scanning -> BusyPanel("Leyendo capacidades del dispositivo")
            is CaptureUiState.Error -> CenterPanel(
                title = "No se pudo abrir la cámara",
                body = state.message,
                action = if (state.canRetry) "Reintentar" else null,
                onAction = onRetry,
            )
            is CaptureUiState.Ready -> Unit
        }
        if (layerPolicy.showScreenFlashOverlay) {
            Box(Modifier.fillMaxSize().background(Color.White))
        }
    }

    if (modeSheetVisible && ready != null && !screenFlashActive) {
        ModalBottomSheet(onDismissRequest = { modeSheetVisible = false }) {
            val isp = ready.endpoint.captureMode == CaptureMode.DEGRADED_YUV
            Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
                Text(
                    if (isp) "Procesamiento del fabricante" else "Captura RAW",
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    if (isp) {
                        "Esta cámara no ofrece acceso RAW utilizable. La imagen llega como YUV " +
                            "después de pasar por el ISP del fabricante. CrudoCam solicita " +
                            "desactivar las mejoras opcionales disponibles, pero no puede " +
                            "eliminar todo el procesamiento previo."
                    } else {
                        "Esta cámara permite acceder a una única captura " +
                            "${ready.opened?.provenance?.displayRawFormat() ?: "RAW"}. " +
                            "CrudoCam genera el JPEG mediante su propio pipeline de revelado, " +
                            "sin usar el JPEG producido por la cámara del fabricante."
                    },
                )
            }
        }
    }

    if (queueSheetVisible && ready != null && !screenFlashActive) {
        ModalBottomSheet(onDismissRequest = { queueSheetVisible = false }) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
                Text(stringResource(R.string.captures), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                ready.recentJobs.takeLast(8).reversed().forEach { job ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(formatJobTime(job.requestedAtEpochMs))
                        Text(job.status.productionLabel(), color = Bone.copy(alpha = 0.72f))
                    }
                }
                if (ready.recentJobs.isEmpty()) Text(stringResource(R.string.no_pending_captures))
            }
        }
    }

    if (!screenFlashActive) {
        IspNotice(
            ready = ready,
            acknowledged = settings.ispNoticeAcknowledged,
            onAcknowledge = onAcknowledgeIspNotice,
        )
    }
}

@Composable
private fun BoxScope.CameraControlBar(
    ready: CaptureUiState.Ready,
    settings: UserSettings,
    onThumbnail: () -> Unit,
    onQueue: () -> Unit,
    onShutter: () -> Unit,
    onSwitchCamera: () -> Boolean,
) {
    val active = ready.recentJobs.count { it.status.isActive }
    if (active > 0) {
        QueuePill(
            active = active,
            onClick = onQueue,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 116.dp),
        )
    }
    Row(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(Ink.copy(alpha = 0.96f))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (cameraSideOrder(settings.leftHandedLayout).first() == CameraSideControl.SWITCH_CAMERA) {
            SwitchCameraControl(
                visible = ready.frontEndpoint != null && ready.backEndpoint != null,
                enabled = ready.opened != null,
                large = settings.largeControls,
                onClick = onSwitchCamera,
                alignment = Alignment.CenterStart,
            )
            Shutter(ready.opened != null, settings.largeControls, onShutter)
            ThumbnailControl(ready, settings.largeControls, onThumbnail, Alignment.CenterEnd)
        } else {
            ThumbnailControl(ready, settings.largeControls, onThumbnail, Alignment.CenterStart)
            Shutter(ready.opened != null, settings.largeControls, onShutter)
            SwitchCameraControl(
                visible = ready.frontEndpoint != null && ready.backEndpoint != null,
                enabled = ready.opened != null,
                large = settings.largeControls,
                onClick = onSwitchCamera,
                alignment = Alignment.CenterEnd,
            )
        }
    }
}

@Composable
private fun ThumbnailControl(
    ready: CaptureUiState.Ready,
    large: Boolean,
    onThumbnail: () -> Unit,
    alignment: Alignment,
) {
    val galleryDescription = stringResource(R.string.open_gallery)
    Box(Modifier.width(if (large) 82.dp else 72.dp), contentAlignment = alignment) {
        ready.lastPhotoUri?.let { uri ->
            MediaThumbnail(
                uri = uri,
                modifier = Modifier
                    .size(if (large) 68.dp else 58.dp)
                    .clickable(onClick = onThumbnail)
                    .semantics { contentDescription = galleryDescription },
            )
        }
    }
}

@Composable
private fun QueuePill(
    active: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pendingDescription = pluralStringResource(
        R.plurals.pending_captures_description,
        active,
        active,
    )
    Row(
        modifier = modifier
            .background(Charcoal.copy(alpha = 0.94f), RoundedCornerShape(18.dp))
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .semantics { contentDescription = pendingDescription },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(7.dp))
        Text(pluralStringResource(R.plurals.processing_photos, active, active))
    }
}

@Composable
private fun SwitchCameraControl(
    visible: Boolean,
    enabled: Boolean,
    large: Boolean,
    onClick: () -> Boolean,
    alignment: Alignment,
) {
    val switchDescription = stringResource(R.string.camera_switch)
    Box(
        Modifier.width(if (large) 82.dp else 72.dp),
        contentAlignment = alignment,
    ) {
        if (visible) {
            IconButton(
                onClick = { onClick() },
                enabled = enabled,
                modifier = Modifier.size(if (large) 60.dp else 52.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Cameraswitch,
                    contentDescription = switchDescription,
                    tint = Bone.copy(alpha = if (enabled) 1f else 0.35f),
                    modifier = Modifier.size(if (large) 30.dp else 26.dp),
                )
            }
        }
    }
}

@Composable
private fun Shutter(enabled: Boolean, large: Boolean, onClick: () -> Unit) {
    val shutterDescription = stringResource(R.string.take_photo)
    Box(
        modifier = Modifier
            .size(if (large) 90.dp else 78.dp)
            .border(2.dp, Bone.copy(alpha = if (enabled) 1f else 0.35f), CircleShape)
            .padding(7.dp)
            .background(if (enabled) Bone else Bone.copy(alpha = 0.25f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = shutterDescription },
    )
}

@Composable
private fun SettingsButton(large: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(if (large) 56.dp else 48.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = stringResource(R.string.open_settings),
                tint = Bone,
                modifier = Modifier.size(if (large) 30.dp else 25.dp),
            )
        }
    }
}

@Composable
private fun FlashButton(
    ready: CaptureUiState.Ready,
    large: Boolean,
    onClick: () -> Unit,
) {
    val capability = ready.endpoint.flashCapability
    val visible = capability.hardwareAvailable || ready.endpoint.lensFacing == LensFacing.FRONT
    if (!visible) return
    val description = when (ready.flashMode) {
        UserFlashMode.OFF -> stringResource(R.string.flash_off)
        UserFlashMode.AUTO -> stringResource(R.string.flash_auto)
        UserFlashMode.ON -> stringResource(R.string.flash_on)
        UserFlashMode.SCREEN -> stringResource(R.string.flash_screen)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(if (large) 56.dp else 48.dp)
                .background(Charcoal.copy(alpha = 0.78f), CircleShape),
        ) {
            Icon(
                imageVector = when (ready.flashMode) {
                    UserFlashMode.OFF -> Icons.Filled.FlashOff
                    UserFlashMode.AUTO -> Icons.Filled.FlashAuto
                    UserFlashMode.ON -> Icons.Filled.FlashOn
                    UserFlashMode.SCREEN -> Icons.Filled.LightMode
                },
                contentDescription = description,
                tint = if (ready.flashMode == UserFlashMode.OFF) Bone.copy(alpha = 0.75f) else RawAmber,
                modifier = Modifier.size(if (large) 30.dp else 25.dp),
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CaptureModeBadge(
    ready: CaptureUiState.Ready,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val modeDescription = stringResource(R.string.capture_mode_info)
    val isp = ready.endpoint.captureMode == CaptureMode.DEGRADED_YUV
    val color = if (isp) CompatibleBlue else RawAmber
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        Text(
            text = if (isp) "ISP" else "RAW",
            color = color,
            modifier = Modifier
                .border(1.dp, color, RoundedCornerShape(4.dp))
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .semantics { contentDescription = modeDescription },
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun CameraViewport(
    ready: CaptureUiState.Ready,
    onAttach: (SurfaceTexture, Int, Int) -> IntSize?,
    onDetach: (SurfaceTexture) -> Unit,
    onView: (TextureView?) -> Unit,
    gridMode: GridMode,
    showLevel: Boolean,
    showOverlays: Boolean,
) {
    val isPortrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
    val sensorRatio = ready.aspectRatio.sensorRatio
    val viewportModifier = when {
        sensorRatio == null -> Modifier.fillMaxSize()
        isPortrait -> Modifier.fillMaxWidth().aspectRatio((1.0 / sensorRatio).toFloat())
        else -> Modifier
            .fillMaxHeight()
            .aspectRatio(sensorRatio.toFloat(), matchHeightConstraintsFirst = true)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        key(ready.previewGeneration) {
            AndroidView(
                modifier = viewportModifier,
                factory = { context ->
                    TextureView(context).apply {
                        onView(this)
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int,
                            ) {
                                onAttach(surface, width, height)?.let {
                                    configurePreviewTransform(
                                        this@apply,
                                        width,
                                        height,
                                        it,
                                        mirrorHorizontally = CameraOrientation.shouldMirrorPreview(
                                            ready.endpoint.lensFacing,
                                        ),
                                    )
                                }
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int,
                            ) {
                                ready.opened?.previewSize?.let {
                                    configurePreviewTransform(
                                        this@apply,
                                        width,
                                        height,
                                        it,
                                        mirrorHorizontally = CameraOrientation.shouldMirrorPreview(
                                            ready.endpoint.lensFacing,
                                        ),
                                    )
                                }
                            }

                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                onView(null)
                                onDetach(surface)
                                return true
                            }

                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                        }
                    }
                },
                update = { view ->
                    onView(view)
                    ready.opened?.previewSize?.let {
                        configurePreviewTransform(
                            view,
                            view.width,
                            view.height,
                            it,
                            mirrorHorizontally = CameraOrientation.shouldMirrorPreview(
                                ready.endpoint.lensFacing,
                            ),
                        )
                    }
                },
            )
            if (showOverlays && gridMode != GridMode.OFF) {
                CameraGrid(modifier = viewportModifier, mode = gridMode)
            }
            if (showOverlays && showLevel) {
                CameraLevel(modifier = viewportModifier)
            }
        }
    }
}

@Composable
private fun CameraGrid(modifier: Modifier, mode: GridMode) {
    val divisions = when (mode) {
        GridMode.THIRDS -> 3
        GridMode.FOUR_BY_FOUR -> 4
        GridMode.OFF -> return
    }
    Canvas(modifier = modifier) {
        val lineColor = Color.White.copy(alpha = 0.32f)
        for (index in 1 until divisions) {
            val x = size.width * index / divisions
            val y = size.height * index / divisions
            drawLine(lineColor, start = androidx.compose.ui.geometry.Offset(x, 0f),
                end = androidx.compose.ui.geometry.Offset(x, size.height), strokeWidth = 1.dp.toPx())
            drawLine(lineColor, start = androidx.compose.ui.geometry.Offset(0f, y),
                end = androidx.compose.ui.geometry.Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }
    }
}

@Composable
private fun CameraLevel(modifier: Modifier) {
    val context = LocalContext.current
    val sensorManager = remember {
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    }
    val sensor = remember(sensorManager) {
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    }
    var angle by remember { mutableFloatStateOf(0f) }
    var flatEnough by remember { mutableStateOf(false) }
    DisposableEffect(sensorManager, sensor) {
        if (sensor == null) return@DisposableEffect onDispose { }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0]
                val y = event.values[1]
                flatEnough = (x * x + y * y) < 0.8f
                angle = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sensorManager.unregisterListener(listener) }
    }
    if (sensor == null) return
    Canvas(modifier = modifier) {
        val center = center
        val isLevel = flatEnough || kotlin.math.abs(angle) < 1.5f
        val color = if (isLevel) Color(0xFF65D68A) else Color.White.copy(alpha = 0.78f)
        rotate(degrees = if (flatEnough) 0f else angle, pivot = center) {
            val halfWidth = size.width * 0.12f
            drawLine(
                color = color,
                start = androidx.compose.ui.geometry.Offset(center.x - halfWidth, center.y),
                end = androidx.compose.ui.geometry.Offset(center.x + halfWidth, center.y),
                strokeWidth = 2.dp.toPx(),
            )
        }
        drawCircle(color = color, radius = 3.dp.toPx(), center = center)
    }
}

@Composable
private fun IspNotice(
    ready: CaptureUiState.Ready?,
    acknowledged: Boolean,
    onAcknowledge: () -> Unit,
) {
    if (ready?.endpoint?.captureMode != CaptureMode.DEGRADED_YUV) return
    var visible by remember(acknowledged) { mutableStateOf(!acknowledged) }
    if (visible) {
        AlertDialog(
            onDismissRequest = {
                onAcknowledge()
                visible = false
            },
            title = { Text(stringResource(R.string.manufacturer_processing)) },
            text = {
                Text(
                    "Esta cámara entrega una señal YUV que ya pasó por el ISP del fabricante. " +
                        "CrudoCam solicita desactivar las mejoras opcionales disponibles.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    onAcknowledge()
                    visible = false
                }) { Text(stringResource(R.string.understood)) }
            },
        )
    }
}

@Composable
private fun BusyPanel(message: String) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(color = RawAmber, strokeWidth = 2.dp)
        Spacer(Modifier.height(20.dp))
        Text(message, color = Bone)
    }
}

@Composable
private fun CenterPanel(
    title: String,
    body: String,
    action: String?,
    onAction: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = Bone, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(body, color = Bone.copy(alpha = 0.72f))
        if (action != null) {
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(containerColor = RawAmber),
            ) { Text(action) }
        }
    }
}

private fun configurePreviewTransform(
    view: TextureView,
    viewWidth: Int,
    viewHeight: Int,
    previewSize: IntSize,
    mirrorHorizontally: Boolean,
) {
    if (viewWidth == 0 || viewHeight == 0) return
    val rotation = view.display?.rotation ?: Surface.ROTATION_0
    val matrix = Matrix()
    val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
    val centerX = viewRect.centerX()
    val centerY = viewRect.centerY()
    if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
        val bufferRect = RectF(
            0f,
            0f,
            previewSize.height.toFloat(),
            previewSize.width.toFloat(),
        )
        bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
        matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
        val scale = maxOf(
            viewHeight.toFloat() / previewSize.height,
            viewWidth.toFloat() / previewSize.width,
        )
        matrix.postScale(scale, scale, centerX, centerY)
        matrix.postRotate((90 * (rotation - 2)).toFloat(), centerX, centerY)
    } else if (rotation == Surface.ROTATION_180) {
        matrix.postRotate(180f, centerX, centerY)
    }
    if (mirrorHorizontally) matrix.postScale(-1f, 1f, centerX, centerY)
    view.setTransform(matrix)
}

private fun com.crudocam.core.SourceProvenance.displayRawFormat(): String = when (this) {
    com.crudocam.core.SourceProvenance.OFFICIAL_RAW_SENSOR -> "RAW_SENSOR"
    com.crudocam.core.SourceProvenance.PACKED_RAW10 -> "RAW10"
    com.crudocam.core.SourceProvenance.PACKED_RAW12 -> "RAW12"
    com.crudocam.core.SourceProvenance.PACKED_RAW14 -> "RAW14"
    com.crudocam.core.SourceProvenance.EXPERIMENTAL_VENDOR_RAW -> "RAW"
    com.crudocam.core.SourceProvenance.DEGRADED_YUV_OEM -> "YUV"
}

private fun CaptureJobStatus.productionLabel(): String = when (this) {
    CaptureJobStatus.QUEUED -> "En cola"
    CaptureJobStatus.ACQUIRING -> "Capturando"
    CaptureJobStatus.PROCESSING, CaptureJobStatus.SAVING -> "Procesando"
    CaptureJobStatus.COMPLETED -> "Completada"
    CaptureJobStatus.CANCELLED -> "Cancelada"
    CaptureJobStatus.FAILED -> "Falló"
}

private fun formatJobTime(epochMs: Long): String =
    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
        .format(java.util.Date(epochMs))

private fun vibrateShutter(context: Context) {
    context.getSystemService(Vibrator::class.java)
        ?.vibrate(VibrationEffect.createOneShot(18L, 90))
}

private fun vibrateRejected(context: Context) {
    context.getSystemService(Vibrator::class.java)
        ?.vibrate(VibrationEffect.createOneShot(35L, 45))
}
