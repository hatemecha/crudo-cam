package com.crudocam.app.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UserSettingsRepositoryTest {
    @Test
    fun `reads and writes settings`() = runBlocking {
        val file = Files.createTempDirectory("settings").resolve("settings.preferences_pb").toFile()
        val firstJob = SupervisorJob()
        val firstScope = CoroutineScope(firstJob + Dispatchers.IO)
        val firstStore = PreferenceDataStoreFactory.create(scope = firstScope) { file }
        val firstRepository = UserSettingsRepository(firstStore)

        assertEquals(SettingsDefaults.value, firstRepository.settings.first())
        firstRepository.update {
            it.copy(
                gridMode = GridMode.FOUR_BY_FOUR,
                jpegQualityPreset = JpegQualityPreset.STANDARD,
            )
        }
        assertEquals(GridMode.FOUR_BY_FOUR, firstRepository.settings.first().gridMode)
        assertEquals(
            JpegQualityPreset.STANDARD,
            UserSettingsRepository(firstStore).settings.first().jpegQualityPreset,
        )

        firstJob.cancelAndJoin()
    }

    @Test
    fun `unknown persisted values migrate to safe defaults`() = runBlocking {
        val file = Files.createTempDirectory("settings-unknown")
            .resolve("settings.preferences_pb")
            .toFile()
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(scope = scope) { file }
        store.edit { it[stringPreferencesKey("grid_mode")] = "FUTURE_GRID" }

        val settings = UserSettingsRepository(store).settings.first()

        assertEquals(GridMode.THIRDS, settings.gridMode)
        job.cancelAndJoin()
    }

    @Test
    fun `legacy mirrored selfie preference is not carried into the new opt in setting`() =
        runBlocking {
            val file = Files.createTempDirectory("settings-selfie")
                .resolve("settings.preferences_pb")
                .toFile()
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.IO)
            val store = PreferenceDataStoreFactory.create(scope = scope) { file }
            store.edit {
                it[booleanPreferencesKey("save_selfies_as_previewed")] = true
            }

            val settings = UserSettingsRepository(store).settings.first()

            assertFalse(settings.mirrorSavedSelfies)
            job.cancelAndJoin()
        }
}
