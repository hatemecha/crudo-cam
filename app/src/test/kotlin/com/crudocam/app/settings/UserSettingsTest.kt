package com.crudocam.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserSettingsTest {
    @Test
    fun `recommended defaults are explicit`() {
        val settings = SettingsDefaults.value

        assertEquals(GridMode.THIRDS, settings.gridMode)
        assertTrue(settings.showLevel)
        assertTrue(settings.volumeButtonsShutter)
        assertTrue(settings.keepScreenOn)
        assertEquals(OutputResolution.MAXIMUM, settings.outputResolution)
        assertEquals(24.0, settings.outputResolution.maximumMegapixels, 0.0)
        assertEquals(95, settings.jpegQualityPreset.quality)
        assertFalse(settings.savePreviewReference)
        assertEquals(
            PreviewReferenceRetention.THIRTY_DAYS,
            settings.previewReferenceRetention,
        )
        assertFalse(settings.geotaggingEnabled)
    }

    @Test
    fun `unknown enum values fall back safely`() {
        assertEquals(
            GridMode.THIRDS,
            enumOrDefault("FUTURE_GRID", GridMode.THIRDS),
        )
    }

    @Test
    fun `resolution and jpeg presets resolve to pipeline values`() {
        assertEquals(24.0, OutputResolution.MAXIMUM.maximumMegapixels, 0.0)
        assertEquals(12.0, OutputResolution.BALANCED.maximumMegapixels, 0.0)
        assertEquals(6.0, OutputResolution.COMPACT.maximumMegapixels, 0.0)
        assertEquals(89, JpegQualityPreset.STANDARD.quality)
    }
}
