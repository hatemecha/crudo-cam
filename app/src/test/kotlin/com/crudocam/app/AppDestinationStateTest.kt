package com.crudocam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AppDestinationStateTest {
    @Test
    fun `settings return destination survives recreation`() {
        val destination = AppDestination.Settings(SettingsReturn.GALLERY)

        assertEquals(destination, decodeAppDestination(encodeAppDestination(destination)))
    }

    @Test
    fun `invalid saved viewer falls back to gallery`() {
        assertEquals(
            AppDestination.Gallery,
            decodeAppDestination(listOf("viewer", "invalid")),
        )
    }
}
