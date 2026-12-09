package com.crudocam.app.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.crudocam.app.R
import com.crudocam.app.BuildConfig
import androidx.core.content.ContextCompat
import com.crudocam.app.Bone
import com.crudocam.app.Charcoal
import com.crudocam.app.Ink
import com.crudocam.app.PreviewStorageStats
import com.crudocam.app.RawAmber
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    settings: UserSettings,
    captureFormat: String,
    loadPreviewStats: suspend () -> PreviewStorageStats,
    onUpdate: ((UserSettings) -> UserSettings) -> Unit,
    onRestoreDefaults: () -> Unit,
    onResetEducation: () -> Unit,
    onDeletePreviews: suspend () -> Int,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var selector by remember { mutableStateOf<Selector?>(null) }
    var confirmation by remember { mutableStateOf<Confirmation?>(null) }
    var previewStats by remember { mutableStateOf(PreviewStorageStats(0, 0L)) }
    var aboutVisible by remember { mutableStateOf(false) }
    var transientText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        onUpdate { it.copy(geotaggingEnabled = granted) }
        if (!granted) transientText = "La ubicación seguirá desactivada"
    }

    LaunchedEffect(Unit) {
        previewStats = loadPreviewStats()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .background(Ink)
                .padding(horizontal = 8.dp, vertical = 8.dp),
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
                "Configuración",
                modifier = Modifier.weight(1f),
                color = Bone,
                style = MaterialTheme.typography.titleLarge,
            )
            TextButton(onClick = { confirmation = Confirmation.RestoreDefaults }) {
                Text(stringResource(R.string.reset))
            }
        }
        LazyColumn(Modifier.fillMaxSize().widthIn(max = 720.dp)) {
            item { SettingsSection("Cámara") }
            item {
                ChoiceSetting(
                    title = "Cuadrícula",
                    value = settings.gridMode.label,
                    onClick = { selector = Selector.Grid },
                )
            }
            item {
                SwitchSetting("Nivel", settings.showLevel) {
                    onUpdate { value -> value.copy(showLevel = it) }
                }
            }
            item {
                SwitchSetting(
                    "Usar botones de volumen para disparar",
                    settings.volumeButtonsShutter,
                ) { enabled ->
                    onUpdate { it.copy(volumeButtonsShutter = enabled) }
                }
            }
            item {
                SwitchSetting("Mantener la pantalla encendida", settings.keepScreenOn) {
                    onUpdate { value -> value.copy(keepScreenOn = it) }
                }
            }
            item {
                SwitchSetting(
                    stringResource(R.string.mirror_saved_selfies),
                    settings.mirrorSavedSelfies,
                    stringResource(R.string.mirror_saved_selfies_description),
                ) { enabled ->
                    onUpdate { it.copy(mirrorSavedSelfies = enabled) }
                }
            }
            item {
                SwitchSetting("Diseño para mano izquierda", settings.leftHandedLayout) {
                    onUpdate { value -> value.copy(leftHandedLayout = it) }
                }
            }

            item { SettingsSection("Captura") }
            item {
                ChoiceSetting(
                    title = "Tamaño de las fotos",
                    value = settings.outputResolution.label,
                    supporting = settings.outputResolution.description,
                    onClick = { selector = Selector.Resolution },
                )
            }
            item {
                ChoiceSetting(
                    title = "Calidad JPEG",
                    value = settings.jpegQualityPreset.label,
                    supporting = "Alta reduce la pérdida antes de compartir.",
                    onClick = { selector = Selector.Jpeg },
                )
            }
            item {
                SwitchSetting(
                    "Sonido al disparar",
                    settings.shutterSound,
                    "Algunos teléfonos o regiones pueden forzar el sonido de cámara.",
                ) { enabled ->
                    onUpdate { it.copy(shutterSound = enabled) }
                }
            }
            item {
                SwitchSetting("Vibración al disparar", settings.hapticFeedback) {
                    onUpdate { value -> value.copy(hapticFeedback = it) }
                }
            }

            item { SettingsSection("Galería") }
            item {
                SwitchSetting("Confirmar antes de eliminar", settings.confirmBeforeDelete) {
                    onUpdate { value -> value.copy(confirmBeforeDelete = it) }
                }
            }
            item {
                ChoiceSetting(
                    title = "Orden de la galería",
                    value = settings.galleryOrder.label,
                    onClick = { selector = Selector.Gallery },
                )
            }
            item {
                SwitchSetting(
                    "Mostrar etiquetas RAW/ISP",
                    settings.showProvenanceBadges,
                ) { enabled ->
                    onUpdate { it.copy(showProvenanceBadges = enabled) }
                }
            }

            item { SettingsSection("Privacidad") }
            item {
                SwitchSetting(
                    "Guardar ubicación en las fotos",
                    settings.geotaggingEnabled,
                    "Si hay una ubicación reciente disponible, las coordenadas quedan dentro " +
                        "del JPEG y pueden compartirse.",
                ) { enabled ->
                    if (!enabled) {
                        onUpdate { it.copy(geotaggingEnabled = false) }
                    } else {
                        val alreadyGranted =
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            ) == PackageManager.PERMISSION_GRANTED
                        if (alreadyGranted) {
                            onUpdate { it.copy(geotaggingEnabled = true) }
                        } else {
                            locationLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                ),
                            )
                        }
                    }
                }
            }
            item {
                if (previewStats.count > 0) {
                    ActionSetting(
                        "Eliminar referencias de comparación anteriores · " +
                            previewStorageText(previewStats),
                    ) { confirmation = Confirmation.DeletePreviews }
                }
            }

            item { SettingsSection("Accesibilidad") }
            item {
                SwitchSetting("Controles grandes", settings.largeControls) {
                    onUpdate { value -> value.copy(largeControls = it) }
                }
            }
            item {
                ChoiceSetting(
                    title = "Animaciones",
                    value = settings.animationPreference.label,
                    onClick = { selector = Selector.Animations },
                )
            }

            item { SettingsSection("Información") }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.crudocam_version)) },
                    trailingContent = { Text(BuildConfig.VERSION_NAME) },
                    colors = settingsItemColors(),
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.current_capture_format)) },
                    trailingContent = { Text(captureFormat) },
                    colors = settingsItemColors(),
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.save_folder)) },
                    supportingContent = { Text(stringResource(R.string.save_folder_value)) },
                    colors = settingsItemColors(),
                )
            }
            item {
                ActionSetting("Volver a mostrar avisos") {
                    onResetEducation()
                    transientText = "Los avisos educativos volverán a mostrarse"
                }
            }
            item {
                ActionSetting("Restaurar configuración predeterminada") {
                    confirmation = Confirmation.RestoreDefaults
                }
            }
            item { ActionSetting("Acerca de CrudoCam") { aboutVisible = true } }
            item {
                transientText?.let {
                    Text(
                        it,
                        modifier = Modifier.padding(24.dp),
                        color = Bone.copy(alpha = 0.75f),
                    )
                }
            }
        }
    }

    selector?.let { active ->
        SelectorDialog(
            selector = active,
            settings = settings,
            onSelect = { selected ->
                onUpdate(selected)
                selector = null
            },
            onDismiss = { selector = null },
        )
    }
    confirmation?.let { active ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = {
                Text(
                    if (active == Confirmation.DeletePreviews) {
                        "Eliminar vistas previas"
                    } else {
                        "Restaurar configuración"
                    },
                )
            },
            text = {
                Text(
                    if (active == Confirmation.DeletePreviews) {
                        "Se eliminarán únicamente los datos privados de comparación. " +
                            "Las fotografías finales quedarán intactas."
                    } else {
                        "Todas las opciones volverán a sus valores recomendados."
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmation = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val action = confirmation
                    confirmation = null
                    if (action == Confirmation.RestoreDefaults) {
                        onRestoreDefaults()
                        transientText = "Configuración restablecida"
                    } else {
                        scope.launch {
                            val deleted = onDeletePreviews()
                            previewStats = loadPreviewStats()
                            transientText = "$deleted vistas previas eliminadas"
                        }
                    }
                }) { Text(stringResource(R.string.confirm)) }
            },
        )
    }
    if (aboutVisible) {
        AlertDialog(
            onDismissRequest = { aboutVisible = false },
            title = { Text(stringResource(R.string.about_crudocam)) },
            text = {
                Text(
                    "CrudoCam captura RAW cuando Android lo permite y genera el JPEG mediante " +
                        "su propio pipeline. En cámaras sin RAW utiliza YUV después del ISP del " +
                        "fabricante. No usa nube, cuentas ni analytics.",
                )
            },
            confirmButton = {
                TextButton(onClick = { aboutVisible = false }) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
}

@Composable
private fun SettingsSection(title: String) {
    Column(Modifier.fillMaxWidth().background(Charcoal)) {
        HorizontalDivider(color = Ink)
        Text(
            title,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
            color = RawAmber,
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

@Composable
private fun SwitchSetting(
    title: String,
    checked: Boolean,
    supporting: String? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        modifier = Modifier.toggleable(
            value = checked,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
        headlineContent = { Text(title) },
        supportingContent = supporting?.let { { Text(it) } },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Ink,
                    checkedTrackColor = RawAmber,
                    uncheckedThumbColor = Bone.copy(alpha = 0.72f),
                    uncheckedTrackColor = Charcoal,
                    uncheckedBorderColor = Bone.copy(alpha = 0.48f),
                ),
            )
        },
        colors = settingsItemColors(),
    )
}

@Composable
private fun ChoiceSetting(
    title: String,
    value: String,
    supporting: String? = null,
    onClick: () -> Unit,
) {
    val settingDescription = stringResource(R.string.setting_value_description, title, value)
    ListItem(
        modifier = Modifier
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = settingDescription
            },
        headlineContent = { Text(title) },
        supportingContent = supporting?.let { { Text(it) } },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(value, color = Bone.copy(alpha = 0.72f))
                Spacer(Modifier.size(8.dp))
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = Bone.copy(alpha = 0.72f),
                )
            }
        },
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        colors = settingsItemColors(),
    )
}

@Composable
private fun ActionSetting(title: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().background(Ink).padding(horizontal = 12.dp),
    ) {
        Text(title, modifier = Modifier.fillMaxWidth(), color = RawAmber)
    }
}

@Composable
private fun settingsItemColors() = ListItemDefaults.colors(
    containerColor = Ink,
    headlineColor = Bone,
    supportingColor = Bone.copy(alpha = 0.72f),
    trailingIconColor = Bone.copy(alpha = 0.72f),
)

@Composable
private fun SelectorDialog(
    selector: Selector,
    settings: UserSettings,
    onSelect: ((UserSettings) -> UserSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when (selector) {
        Selector.Grid -> "Cuadrícula"
        Selector.Resolution -> "Tamaño de las fotos"
        Selector.Jpeg -> "Calidad JPEG"
        Selector.Gallery -> "Orden de la galería"
        Selector.Animations -> "Animaciones"
    }
    val choices: List<Pair<String, (UserSettings) -> UserSettings>> = when (selector) {
        Selector.Grid -> GridMode.entries.map { value ->
            value.label to { current: UserSettings -> current.copy(gridMode = value) }
        }
        Selector.Resolution -> OutputResolution.entries.map { value ->
            "${value.label} — ${value.description}" to
                { current: UserSettings -> current.copy(outputResolution = value) }
        }
        Selector.Jpeg -> JpegQualityPreset.entries.map { value ->
            value.label to { current: UserSettings -> current.copy(jpegQualityPreset = value) }
        }
        Selector.Gallery -> GalleryOrder.entries.map { value ->
            value.label to { current: UserSettings -> current.copy(galleryOrder = value) }
        }
        Selector.Animations -> AnimationPreference.entries.map { value ->
            value.label to { current: UserSettings -> current.copy(animationPreference = value) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                choices.forEach { (label, transform) ->
                    TextButton(
                        onClick = { onSelect(transform) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(label, modifier = Modifier.fillMaxWidth()) }
                }
            }
        },
        confirmButton = {},
    )
}

private fun previewStorageText(stats: PreviewStorageStats): String {
    val mebibytes = stats.bytes / (1024.0 * 1024.0)
    return "Vistas previas guardadas: ${stats.count} · %.1f MB".format(mebibytes)
}

private enum class Selector {
    Grid,
    Resolution,
    Jpeg,
    Gallery,
    Animations,
}

private enum class Confirmation {
    DeletePreviews,
    RestoreDefaults,
}
