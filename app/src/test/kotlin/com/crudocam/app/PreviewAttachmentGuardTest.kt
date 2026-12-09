package com.crudocam.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewAttachmentGuardTest {
    @Test
    fun `screen flash keeps preview composed and hides controls`() {
        val illuminated = cameraLayerPolicy(ready = true, screenFlashActive = true)
        val restored = cameraLayerPolicy(ready = true, screenFlashActive = false)

        assertTrue(illuminated.composePreview)
        assertFalse(illuminated.showControlsAndGuides)
        assertTrue(illuminated.showScreenFlashOverlay)
        assertTrue(restored.composePreview)
        assertTrue(restored.showControlsAndGuides)
        assertFalse(restored.showScreenFlashOverlay)
    }

    @Test
    fun `left handed layout swaps gallery and camera switch`() {
        assertTrue(cameraSideOrder(leftHanded = false).first() == CameraSideControl.GALLERY)
        assertTrue(
            cameraSideOrder(leftHanded = true).first() == CameraSideControl.SWITCH_CAMERA,
        )
    }

    @Test
    fun `stale preview cannot detach the current camera`() {
        val guard = PreviewAttachmentGuard()
        val oldPreview = Any()
        val currentPreview = Any()

        guard.attach(oldPreview)
        guard.attach(currentPreview)

        assertFalse(guard.detach(oldPreview))
        assertTrue(guard.detach(currentPreview))
    }
}
