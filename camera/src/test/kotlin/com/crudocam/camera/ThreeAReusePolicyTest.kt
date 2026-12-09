package com.crudocam.camera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreeAReusePolicyTest {
    @Test
    fun `recent converged snapshot is reusable`() {
        assertTrue(
            ThreeAReusePolicy.canReuse(
                converged = true,
                receivedAtNs = 1_000_000_000L,
                nowNs = 1_500_000_000L,
            ),
        )
    }

    @Test
    fun `stale or unconverged snapshot is rejected`() {
        assertFalse(
            ThreeAReusePolicy.canReuse(
                converged = true,
                receivedAtNs = 1_000_000_000L,
                nowNs = 1_700_000_001L,
            ),
        )
        assertFalse(
            ThreeAReusePolicy.canReuse(
                converged = false,
                receivedAtNs = 1_000_000_000L,
                nowNs = 1_100_000_000L,
            ),
        )
    }
}
