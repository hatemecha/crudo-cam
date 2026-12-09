package com.crudocam.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashCapturePolicyTest {
    @Test
    fun `off never illuminates`() {
        val policy = FlashCapturePolicy.resolve(
            UserFlashMode.OFF,
            FlashCapability(hardwareAvailable = true, autoAeSupported = true),
            LensFacing.BACK,
        )

        assertEquals(FlashSource.NONE, policy.source)
        assertFalse(policy.requiresPrecapture)
    }

    @Test
    fun `hardware auto uses HAL auto AE`() {
        val policy = FlashCapturePolicy.resolve(
            UserFlashMode.AUTO,
            FlashCapability(hardwareAvailable = true, autoAeSupported = true),
            LensFacing.BACK,
        )

        assertEquals(FlashSource.HARDWARE, policy.source)
        assertEquals(ResolvedFlashMode.HARDWARE_AUTO_AE, policy.mode)
        assertTrue(policy.requiresPrecapture)
    }

    @Test
    fun `hardware on falls back to single only when request keys support it`() {
        val policy = FlashCapturePolicy.resolve(
            UserFlashMode.ON,
            FlashCapability(
                hardwareAvailable = true,
                alwaysAeSupported = false,
                flashModeSupported = true,
                aePrecaptureTriggerSupported = true,
            ),
            LensFacing.BACK,
        )

        assertEquals(ResolvedFlashMode.HARDWARE_SINGLE_FALLBACK, policy.mode)
    }

    @Test
    fun `front without hardware resolves screen flash`() {
        val policy = FlashCapturePolicy.resolve(
            UserFlashMode.SCREEN,
            FlashCapability(externalAeSupported = true),
            LensFacing.FRONT,
        )

        assertEquals(FlashSource.SCREEN, policy.source)
        assertEquals(ResolvedFlashMode.SCREEN_EXTERNAL_AE, policy.mode)
    }

    @Test
    fun `unsupported persisted mode resolves off`() {
        val policy = FlashCapturePolicy.resolve(
            UserFlashMode.AUTO,
            FlashCapability(),
            LensFacing.FRONT,
        )

        assertEquals(ResolvedFlashMode.OFF, policy.mode)
    }
}
