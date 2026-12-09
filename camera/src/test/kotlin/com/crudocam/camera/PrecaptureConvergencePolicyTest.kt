package com.crudocam.camera

import android.hardware.camera2.CameraMetadata
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrecaptureConvergencePolicyTest {
    @Test
    fun `precapture is not accepted as convergence`() {
        assertFalse(
            PrecaptureConvergencePolicy.accepts(
                aeState = CameraMetadata.CONTROL_AE_STATE_PRECAPTURE,
                awbState = CameraMetadata.CONTROL_AWB_STATE_CONVERGED,
                afState = CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED,
                postBoundaryFrameCount = 1,
            ),
        )
    }

    @Test
    fun `converged flash required and locked are accepted after causal boundary`() {
        listOf(
            CameraMetadata.CONTROL_AE_STATE_CONVERGED,
            CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED,
            CameraMetadata.CONTROL_AE_STATE_LOCKED,
        ).forEach { state ->
            assertTrue(
                PrecaptureConvergencePolicy.accepts(
                    aeState = state,
                    awbState = CameraMetadata.CONTROL_AWB_STATE_CONVERGED,
                    afState = CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED,
                    postBoundaryFrameCount = 1,
                ),
            )
        }
    }

    @Test
    fun `HAL with no AE and AWB states requires several post-boundary frames`() {
        assertFalse(PrecaptureConvergencePolicy.accepts(null, null, null, 1))
        assertFalse(PrecaptureConvergencePolicy.accepts(null, null, null, 2))
        assertTrue(PrecaptureConvergencePolicy.accepts(null, null, null, 3))
    }

    @Test
    fun `single missing HAL state is also limited`() {
        assertFalse(
            PrecaptureConvergencePolicy.accepts(
                CameraMetadata.CONTROL_AE_STATE_CONVERGED,
                null,
                null,
                1,
            ),
        )
        assertTrue(
            PrecaptureConvergencePolicy.accepts(
                CameraMetadata.CONTROL_AE_STATE_CONVERGED,
                null,
                null,
                3,
            ),
        )
    }
}
