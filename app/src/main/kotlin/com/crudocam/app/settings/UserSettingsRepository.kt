package com.crudocam.app.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import com.crudocam.core.UserFlashMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

val Context.userSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "user_settings",
)

class UserSettingsRepository(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.userSettingsDataStore)

    val settings: Flow<UserSettings> = dataStore.data
        .catch { failure ->
            if (failure is IOException) emit(emptyPreferences()) else throw failure
        }
        .map(::decode)

    suspend fun update(transform: (UserSettings) -> UserSettings) {
        dataStore.edit { preferences ->
            encode(preferences, transform(decode(preferences)))
        }
    }

    suspend fun restoreDefaults() {
        dataStore.edit { preferences ->
            preferences.clear()
            encode(preferences, SettingsDefaults.value)
        }
    }

    suspend fun migrateInvalidPreviewComparison(): Boolean {
        var migrated = false
        dataStore.edit { preferences ->
            if ((preferences[Keys.DEFAULTS_REVISION] ?: 0) < CURRENT_DEFAULTS_REVISION) {
                preferences[Keys.OUTPUT_RESOLUTION] = OutputResolution.MAXIMUM.name
                preferences[Keys.SAVE_PREVIEW] = false
                preferences[Keys.DEFAULTS_REVISION] = CURRENT_DEFAULTS_REVISION
                migrated = true
            }
        }
        return migrated
    }

    suspend fun resetEducationNotices() {
        dataStore.edit { preferences ->
            preferences[Keys.ISP_NOTICE] = false
        }
    }

    private fun decode(preferences: Preferences): UserSettings {
        val defaults = SettingsDefaults.value
        return UserSettings(
            gridMode = enumOrDefault(preferences[Keys.GRID_MODE], defaults.gridMode),
            showLevel = preferences[Keys.SHOW_LEVEL] ?: defaults.showLevel,
            volumeButtonsShutter =
                preferences[Keys.VOLUME_BUTTONS] ?: defaults.volumeButtonsShutter,
            hapticFeedback = preferences[Keys.HAPTIC] ?: defaults.hapticFeedback,
            shutterSound = preferences[Keys.SHUTTER_SOUND] ?: defaults.shutterSound,
            keepScreenOn = preferences[Keys.KEEP_SCREEN_ON] ?: defaults.keepScreenOn,
            outputResolution = enumOrDefault(
                preferences[Keys.OUTPUT_RESOLUTION],
                defaults.outputResolution,
            ),
            jpegQualityPreset = enumOrDefault(
                preferences[Keys.JPEG_QUALITY],
                defaults.jpegQualityPreset,
            ),
            savePreviewReference =
                preferences[Keys.SAVE_PREVIEW] ?: defaults.savePreviewReference,
            previewReferenceRetention = enumOrDefault(
                preferences[Keys.PREVIEW_RETENTION],
                defaults.previewReferenceRetention,
            ),
            geotaggingEnabled = preferences[Keys.GEOTAGGING] ?: defaults.geotaggingEnabled,
            confirmBeforeDelete =
                preferences[Keys.CONFIRM_DELETE] ?: defaults.confirmBeforeDelete,
            galleryOrder = enumOrDefault(
                preferences[Keys.GALLERY_ORDER],
                defaults.galleryOrder,
            ),
            showProvenanceBadges =
                preferences[Keys.SHOW_PROVENANCE] ?: defaults.showProvenanceBadges,
            largeControls = preferences[Keys.LARGE_CONTROLS] ?: defaults.largeControls,
            leftHandedLayout = preferences[Keys.LEFT_HANDED] ?: defaults.leftHandedLayout,
            animationPreference = enumOrDefault(
                preferences[Keys.ANIMATIONS],
                defaults.animationPreference,
            ),
            mirrorSavedSelfies =
                preferences[Keys.MIRROR_SAVED_SELFIES] ?: defaults.mirrorSavedSelfies,
            backFlashMode = enumOrDefault(
                preferences[Keys.BACK_FLASH_MODE],
                defaults.backFlashMode,
            ),
            frontFlashMode = enumOrDefault(
                preferences[Keys.FRONT_FLASH_MODE],
                defaults.frontFlashMode,
            ),
            ispNoticeAcknowledged =
                preferences[Keys.ISP_NOTICE] ?: defaults.ispNoticeAcknowledged,
        )
    }

    private fun encode(
        preferences: androidx.datastore.preferences.core.MutablePreferences,
        value: UserSettings,
    ) {
        preferences[Keys.GRID_MODE] = value.gridMode.name
        preferences[Keys.SHOW_LEVEL] = value.showLevel
        preferences[Keys.VOLUME_BUTTONS] = value.volumeButtonsShutter
        preferences[Keys.HAPTIC] = value.hapticFeedback
        preferences[Keys.SHUTTER_SOUND] = value.shutterSound
        preferences[Keys.KEEP_SCREEN_ON] = value.keepScreenOn
        preferences[Keys.OUTPUT_RESOLUTION] = value.outputResolution.name
        preferences[Keys.JPEG_QUALITY] = value.jpegQualityPreset.name
        preferences[Keys.SAVE_PREVIEW] = value.savePreviewReference
        preferences[Keys.PREVIEW_RETENTION] = value.previewReferenceRetention.name
        preferences[Keys.GEOTAGGING] = value.geotaggingEnabled
        preferences[Keys.CONFIRM_DELETE] = value.confirmBeforeDelete
        preferences[Keys.GALLERY_ORDER] = value.galleryOrder.name
        preferences[Keys.SHOW_PROVENANCE] = value.showProvenanceBadges
        preferences[Keys.LARGE_CONTROLS] = value.largeControls
        preferences[Keys.LEFT_HANDED] = value.leftHandedLayout
        preferences[Keys.ANIMATIONS] = value.animationPreference.name
        preferences[Keys.MIRROR_SAVED_SELFIES] = value.mirrorSavedSelfies
        preferences[Keys.BACK_FLASH_MODE] = value.backFlashMode.name
        preferences[Keys.FRONT_FLASH_MODE] = value.frontFlashMode.name
        preferences[Keys.ISP_NOTICE] = value.ispNoticeAcknowledged
        preferences[Keys.DEFAULTS_REVISION] = CURRENT_DEFAULTS_REVISION
    }

    private object Keys {
        val GRID_MODE = stringPreferencesKey("grid_mode")
        val SHOW_LEVEL = booleanPreferencesKey("show_level")
        val VOLUME_BUTTONS = booleanPreferencesKey("volume_buttons_shutter")
        val HAPTIC = booleanPreferencesKey("haptic_feedback")
        val SHUTTER_SOUND = booleanPreferencesKey("shutter_sound")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val OUTPUT_RESOLUTION = stringPreferencesKey("output_resolution")
        val JPEG_QUALITY = stringPreferencesKey("jpeg_quality")
        val SAVE_PREVIEW = booleanPreferencesKey("save_preview_reference")
        val PREVIEW_RETENTION = stringPreferencesKey("preview_reference_retention")
        val GEOTAGGING = booleanPreferencesKey("geotagging_enabled")
        val CONFIRM_DELETE = booleanPreferencesKey("confirm_before_delete")
        val GALLERY_ORDER = stringPreferencesKey("gallery_order")
        val SHOW_PROVENANCE = booleanPreferencesKey("show_provenance_badges")
        val LARGE_CONTROLS = booleanPreferencesKey("large_controls")
        val LEFT_HANDED = booleanPreferencesKey("left_handed_layout")
        val ANIMATIONS = stringPreferencesKey("animation_preference")
        val MIRROR_SAVED_SELFIES = booleanPreferencesKey("mirror_saved_selfies")
        val BACK_FLASH_MODE = stringPreferencesKey("back_flash_mode")
        val FRONT_FLASH_MODE = stringPreferencesKey("front_flash_mode")
        val ISP_NOTICE = booleanPreferencesKey("isp_notice_acknowledged")
        val DEFAULTS_REVISION = intPreferencesKey("defaults_revision")
    }

    private companion object {
        const val CURRENT_DEFAULTS_REVISION = 2
    }
}
