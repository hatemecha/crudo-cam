package com.crudocam.app.settings

import com.crudocam.core.UserFlashMode
enum class GridMode(val label: String) {
    OFF("Desactivada"),
    THIRDS("Regla de tercios"),
    FOUR_BY_FOUR("Cuadrícula 4 × 4"),
}

enum class OutputResolution(
    val label: String,
    val description: String,
    val maximumMegapixels: Double,
) {
    MAXIMUM("Alta · hasta 24 MP", "Mayor detalle; la resolución real depende de la cámara.", 24.0),
    BALANCED("Equilibrado", "Recomendado, aproximadamente 12 MP.", 12.0),
    COMPACT("Compacto", "Más rápido y liviano, aproximadamente 6 MP.", 6.0),
}

enum class JpegQualityPreset(val label: String, val quality: Int) {
    HIGH("Alta", 95),
    STANDARD("Estándar", 89),
}

enum class PreviewReferenceRetention(val label: String, val days: Int?) {
    SEVEN_DAYS("7 días", 7),
    THIRTY_DAYS("30 días", 30),
    NINETY_DAYS("90 días", 90),
    NEVER("Nunca", null),
}

enum class GalleryOrder(val label: String) {
    NEWEST_FIRST("Más recientes primero"),
    OLDEST_FIRST("Más antiguas primero"),
}

enum class AnimationPreference(val label: String) {
    SYSTEM("Usar ajuste del sistema"),
    REDUCE("Reducir"),
    NORMAL("Normal"),
}

data class UserSettings(
    val gridMode: GridMode = GridMode.THIRDS,
    val showLevel: Boolean = true,
    val volumeButtonsShutter: Boolean = true,
    val hapticFeedback: Boolean = true,
    val shutterSound: Boolean = true,
    val keepScreenOn: Boolean = true,
    val outputResolution: OutputResolution = OutputResolution.MAXIMUM,
    val jpegQualityPreset: JpegQualityPreset = JpegQualityPreset.HIGH,
    val savePreviewReference: Boolean = false,
    val previewReferenceRetention: PreviewReferenceRetention =
        PreviewReferenceRetention.THIRTY_DAYS,
    val geotaggingEnabled: Boolean = false,
    val confirmBeforeDelete: Boolean = true,
    val galleryOrder: GalleryOrder = GalleryOrder.NEWEST_FIRST,
    val showProvenanceBadges: Boolean = true,
    val largeControls: Boolean = false,
    val leftHandedLayout: Boolean = false,
    val animationPreference: AnimationPreference = AnimationPreference.SYSTEM,
    val mirrorSavedSelfies: Boolean = false,
    val backFlashMode: UserFlashMode = UserFlashMode.OFF,
    val frontFlashMode: UserFlashMode = UserFlashMode.OFF,
    val ispNoticeAcknowledged: Boolean = false,
)

object SettingsDefaults {
    val value = UserSettings()
}

internal inline fun <reified T : Enum<T>> enumOrDefault(value: String?, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == value } ?: fallback
