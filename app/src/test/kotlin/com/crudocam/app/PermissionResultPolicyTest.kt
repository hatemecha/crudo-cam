package com.crudocam.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionResultPolicyTest {
    @Test
    fun `granted permission starts initial capability scan`() {
        assertTrue(
            shouldStartCapabilityScan(
                granted = true,
                state = CaptureUiState.PermissionRequired,
            ),
        )
    }

    @Test
    fun `configuration recreation does not restart an active scan`() {
        assertFalse(
            shouldStartCapabilityScan(
                granted = true,
                state = CaptureUiState.Scanning,
            ),
        )
    }

    @Test
    fun `denied permission never starts a scan`() {
        assertFalse(
            shouldStartCapabilityScan(
                granted = false,
                state = CaptureUiState.PermissionRequired,
            ),
        )
    }
}
