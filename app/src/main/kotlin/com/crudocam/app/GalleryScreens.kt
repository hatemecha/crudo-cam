package com.crudocam.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.pointer.pointerInput
import com.crudocam.core.SourceProvenance
import com.crudocam.storage.GalleryPhoto
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.crudocam.app.settings.GalleryOrder
import com.crudocam.app.settings.UserSettings

@Composable
internal fun GalleryScreen(
    loadPhotos: suspend () -> List<GalleryPhoto>,
    refreshKey: String?,
    settings: UserSettings,
    onBack: () -> Unit,
    onPhoto: (GalleryPhoto) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var photos by remember { mutableStateOf<List<GalleryPhoto>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshGeneration by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshGeneration++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(refreshGeneration, refreshKey, settings.galleryOrder) {
        resultUnlessCancelled { loadPhotos() }
            .onSuccess {
                photos = applyGalleryOrder(it, settings.galleryOrder)
                error = null
            }
            .onFailure { error = it.message ?: "No se pudo abrir la galería" }
    }
    Column(Modifier.fillMaxSize().background(Ink).safeDrawingPadding()) {
        TopBar(
            title = "Galería",
            onBack = onBack,
            showSettingsAction = true,
            onAction = onOpenSettings,
        )
        when {
            error != null -> EmptyGalleryState(error!!)
            photos == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            photos!!.isEmpty() -> EmptyGalleryState("Todavía no hay fotografías de CrudoCam")
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 112.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(photos!!, key = { it.id }) { photo ->
                    val openDescription = stringResource(R.string.open_photo, photo.displayName)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clickable { onPhoto(photo) }
                            .semantics { contentDescription = openDescription },
                    ) {
                        MediaThumbnail(uri = photo.uri, modifier = Modifier.fillMaxSize())
                        if (settings.showProvenanceBadges) {
                            provenanceBadge(photo.provenance)?.let { badge ->
                                Text(
                                    badge,
                                    color = if (badge == "ISP") CompatibleBlue else RawAmber,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(6.dp)
                                        .background(Ink.copy(alpha = 0.82f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 5.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PhotoViewerScreen(
    initialPhoto: GalleryPhoto,
    loadPhotos: suspend () -> List<GalleryPhoto>,
    settings: UserSettings,
    onBack: () -> Unit,
    onDelete: suspend (GalleryPhoto) -> Boolean,
) {
    var photos by remember { mutableStateOf<List<GalleryPhoto>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(initialPhoto.id, settings.galleryOrder) {
        resultUnlessCancelled { loadPhotos() }
            .onSuccess { loaded ->
                val ordered = applyGalleryOrder(loaded, settings.galleryOrder)
                photos = ordered.ifEmpty { listOf(initialPhoto) }
                error = null
            }
            .onFailure { error = it.message ?: "No se pudo abrir la fotografía" }
    }
    when {
        error != null -> Column(
            Modifier.fillMaxSize().background(Ink).safeDrawingPadding(),
        ) {
            TopBar(title = "Foto", onBack = onBack)
            EmptyGalleryState(error!!)
        }
        photos == null -> Box(
            Modifier.fillMaxSize().background(Ink),
            contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator() }
        else -> key(photos!!.firstOrNull()?.id, initialPhoto.id) {
            PhotoPager(
                initialPhoto = initialPhoto,
                initialPhotos = photos!!,
                settings = settings,
                onBack = onBack,
                onDelete = onDelete,
            )
        }
    }
}

@Composable
private fun PhotoPager(
    initialPhoto: GalleryPhoto,
    initialPhotos: List<GalleryPhoto>,
    settings: UserSettings,
    onBack: () -> Unit,
    onDelete: suspend (GalleryPhoto) -> Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photos by remember(initialPhotos) { mutableStateOf(initialPhotos) }
    val initialPage = remember(initialPhoto.id, initialPhotos) {
        initialPhotos.indexOfFirst { it.id == initialPhoto.id }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(initialPage = initialPage) { photos.size }
    var controlsVisible by remember { mutableStateOf(true) }
    var zoomedPhotoId by remember { mutableStateOf<Long?>(null) }
    var pendingDelete by remember { mutableStateOf<GalleryPhoto?>(null) }
    val currentPhoto = photos.getOrNull(pagerState.currentPage) ?: return

    Box(Modifier.fillMaxSize().background(Ink).safeDrawingPadding()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            key = { page -> photos[page].id },
            userScrollEnabled = zoomedPhotoId == null,
        ) { page ->
            val item = photos[page]
            ZoomablePhoto(
                photo = item,
                onTap = { controlsVisible = !controlsVisible },
                onZoomChanged = { zoomed ->
                    if (zoomed) zoomedPhotoId = item.id
                    else if (zoomedPhotoId == item.id) zoomedPhotoId = null
                },
            )
        }

        if (controlsVisible) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Ink.copy(alpha = 0.88f)),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.gallery))
                }
                Text(
                    "${pagerState.currentPage + 1} / ${photos.size}",
                    color = Bone,
                    style = MaterialTheme.typography.labelLarge,
                )
                Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
                    if (settings.showProvenanceBadges) {
                        provenanceBadge(currentPhoto.provenance)?.let { badge ->
                            Text(
                                badge,
                                color = if (badge == "ISP") CompatibleBlue else RawAmber,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Ink.copy(alpha = 0.92f))
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ViewerAction(
                    label = "Compartir",
                    icon = {
                        Icon(Icons.Filled.Share, contentDescription = null)
                    },
                    onClick = { sharePhoto(context, currentPhoto) },
                )
                ViewerAction(
                    label = "Eliminar",
                    icon = {
                        Icon(Icons.Filled.Delete, contentDescription = null)
                    },
                    onClick = {
                        if (settings.confirmBeforeDelete) {
                            pendingDelete = currentPhoto
                        } else {
                            scope.launch {
                                zoomedPhotoId = null
                                deleteFromViewer(
                                    photo = currentPhoto,
                                    photos = photos,
                                    currentPage = pagerState.currentPage,
                                    onDelete = onDelete,
                                    onEmpty = onBack,
                                    onPhotosChanged = { photos = it },
                                    onPageChanged = pagerState::scrollToPage,
                                )
                            }
                        }
                    },
                )
                ViewerAction(
                    label = "Abrir",
                    icon = {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    },
                    onClick = { openWith(context, currentPhoto) },
                )
            }
        }
    }

    pendingDelete?.let { photo ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.delete_photo)) },
            text = { Text(stringResource(R.string.delete_photo_body)) },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                Button(onClick = {
                    pendingDelete = null
                    scope.launch {
                        zoomedPhotoId = null
                        deleteFromViewer(
                            photo = photo,
                            photos = photos,
                            currentPage = pagerState.currentPage,
                            onDelete = onDelete,
                            onEmpty = onBack,
                            onPhotosChanged = { photos = it },
                            onPageChanged = pagerState::scrollToPage,
                        )
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
        )
    }
}

private suspend fun deleteFromViewer(
    photo: GalleryPhoto,
    photos: List<GalleryPhoto>,
    currentPage: Int,
    onDelete: suspend (GalleryPhoto) -> Boolean,
    onEmpty: () -> Unit,
    onPhotosChanged: (List<GalleryPhoto>) -> Unit,
    onPageChanged: suspend (Int) -> Unit,
) {
    if (!onDelete(photo)) return
    val deletedIndex = photos.indexOfFirst { it.id == photo.id }.takeIf { it >= 0 } ?: currentPage
    val remaining = photos.filterNot { it.id == photo.id }
    onPhotosChanged(remaining)
    if (remaining.isEmpty()) {
        onEmpty()
    } else {
        onPageChanged(viewerIndexAfterDeletion(deletedIndex, remaining.size))
    }
}

@Composable
private fun ZoomablePhoto(
    photo: GalleryPhoto,
    onTap: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
) {
    val loadState by fullResolutionBitmap(photo.uri)
    DisposableEffect(loadState) {
        val bitmap = (loadState as? PhotoLoadState.Ready)?.bitmap
        onDispose {
            if (bitmap != null && !bitmap.isRecycled) bitmap.recycle()
        }
    }
    var scale by remember(photo.id) { mutableFloatStateOf(1f) }
    var offset by remember(photo.id) { mutableStateOf(Offset.Zero) }
    var viewport by remember(photo.id) { mutableStateOf(IntSize.Zero) }
    fun updateScale(target: Float) {
        scale = target.coerceIn(1f, 5f)
        if (scale == 1f) offset = Offset.Zero
        onZoomChanged(scale > 1.01f)
    }
    val transformState = rememberTransformableState { _, zoom, pan, _ ->
        updateScale(scale * zoom)
        val maxX = viewport.width * (scale - 1f) / 2f
        val maxY = viewport.height * (scale - 1f) / 2f
        offset = Offset(
            (offset.x + pan.x).coerceIn(-maxX, maxX),
            (offset.y + pan.y).coerceIn(-maxY, maxY),
        )
    }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it }
            .transformable(
                state = transformState,
                canPan = { scale > 1.01f },
                lockRotationOnZoomPan = true,
            )
            .pointerInput(photo.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        updateScale(if (scale > 1.01f) 1f else 2.5f)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        when (val state = loadState) {
            PhotoLoadState.Loading -> CircularProgressIndicator()
            is PhotoLoadState.Error -> Text(
                state.message,
                color = Bone.copy(alpha = 0.72f),
                modifier = Modifier.padding(32.dp),
            )
            is PhotoLoadState.Ready -> Image(
                bitmap = state.bitmap.asImageBitmap(),
                contentDescription = photo.displayName,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
internal fun DiagnosticsScreen(
    loadText: suspend () -> String,
    onReconcile: suspend () -> Int,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("Cargando diagnóstico…") }
    LaunchedEffect(Unit) { text = loadText() }
    Column(
        Modifier.fillMaxSize().background(Ink).safeDrawingPadding().padding(horizontal = 16.dp),
    ) {
        TopBar(title = "Diagnóstico DEV", onBack = onBack)
        Text(
            text,
            modifier = Modifier.weight(1f),
            color = Bone,
            style = MaterialTheme.typography.bodySmall,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(onClick = {
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                        },
                        "Compartir diagnóstico",
                    ),
                )
            }) { Text(stringResource(R.string.share_diagnostics)) }
            TextButton(onClick = {
                scope.launch {
                    val removed = onReconcile()
                    text = loadText() + "\nEntradas huérfanas eliminadas=$removed"
                }
            }) { Text(stringResource(R.string.rebuild_catalog)) }
        }
    }
}

@Composable
private fun TopBar(
    title: String,
    onBack: () -> Unit,
    showSettingsAction: Boolean = false,
    onAction: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = RawAmber,
            )
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = Bone,
            style = MaterialTheme.typography.titleLarge,
        )
        if (showSettingsAction && onAction != null) {
            IconButton(onClick = onAction) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = stringResource(R.string.open_settings),
                    tint = Bone,
                )
            }
        }
    }
}

@Composable
private fun RowScope.ViewerAction(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.weight(1f),
    ) {
        icon()
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EmptyGalleryState(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(message, color = Bone.copy(alpha = 0.72f))
    }
}

@Composable
internal fun MediaThumbnail(uri: Uri, modifier: Modifier = Modifier) {
    val bitmap by mediaBitmap(uri, 256)
    Box(modifier.background(Charcoal), contentAlignment = Alignment.Center) {
        if (bitmap == null) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        } else {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun mediaBitmap(uri: Uri, maximumSize: Int): State<Bitmap?> {
    val resolver = LocalContext.current.contentResolver
    return produceState<Bitmap?>(initialValue = null, uri, maximumSize) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                resolver.loadThumbnail(uri, Size(maximumSize, maximumSize), null)
            }.getOrNull()
        }
    }
}

@Composable
private fun fullResolutionBitmap(uri: Uri): State<PhotoLoadState> {
    val resolver = LocalContext.current.contentResolver
    return produceState<PhotoLoadState>(initialValue = PhotoLoadState.Loading, uri) {
        value = withContext(Dispatchers.IO) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                useRequiredStream(
                    stream = resolver.openInputStream(uri),
                    unavailableMessage = "No se pudo abrir el JPEG",
                ) {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                val sample = imageDecodeSampleSize(
                    width = bounds.outWidth,
                    height = bounds.outHeight,
                    maximumSide = VIEWER_MAXIMUM_SIDE,
                )
                val bitmap = useRequiredStream(
                    stream = resolver.openInputStream(uri),
                    unavailableMessage = "No se pudo volver a abrir el JPEG",
                ) {
                    BitmapFactory.decodeStream(
                        it,
                        null,
                        BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        },
                    )
                } ?: error("No se pudo decodificar el JPEG")
                PhotoLoadState.Ready(bitmap)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Throwable) {
                PhotoLoadState.Error(failure.message ?: "No se pudo mostrar la fotografía")
            }
        }
    }
}

internal inline fun <T : Closeable, R> useRequiredStream(
    stream: T?,
    unavailableMessage: String,
    block: (T) -> R,
): R = (stream ?: error(unavailableMessage)).use(block)

internal fun imageDecodeSampleSize(width: Int, height: Int, maximumSide: Int): Int {
    if (width <= 0 || height <= 0 || maximumSide <= 0) return 1
    var sample = 1
    while (maxOf(width, height) / sample > maximumSide) sample *= 2
    return sample
}

internal fun viewerIndexAfterDeletion(deletedIndex: Int, remainingCount: Int): Int =
    if (remainingCount <= 0) 0 else deletedIndex.coerceIn(0, remainingCount - 1)

internal fun <T> applyGalleryOrder(items: List<T>, order: GalleryOrder): List<T> =
    if (order == GalleryOrder.OLDEST_FIRST) items.reversed() else items

private sealed interface PhotoLoadState {
    data object Loading : PhotoLoadState
    data class Ready(val bitmap: Bitmap) : PhotoLoadState
    data class Error(val message: String) : PhotoLoadState
}

private const val VIEWER_MAXIMUM_SIDE = 4096

private fun provenanceBadge(provenance: SourceProvenance?): String? = when (provenance) {
    SourceProvenance.DEGRADED_YUV_OEM -> "ISP"
    null -> null
    else -> "RAW"
}

private fun sharePhoto(context: android.content.Context, photo: GalleryPhoto) {
    context.startActivity(
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = photo.mimeType
                putExtra(Intent.EXTRA_STREAM, photo.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "Compartir fotografía",
        ),
    )
}

private fun openWith(context: android.content.Context, photo: GalleryPhoto) {
    context.startActivity(
        Intent.createChooser(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(photo.uri, photo.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "Abrir con…",
        ),
    )
}
