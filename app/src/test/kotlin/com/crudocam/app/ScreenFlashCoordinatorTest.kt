package com.crudocam.app

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenFlashCoordinatorTest {
    @Test
    fun `overlay is acknowledged before capture and restored afterwards`() = runBlocking {
        val coordinator = ScreenFlashCoordinator()
        val illuminate = async { coordinator.illuminate() }
        yield()

        assertTrue(coordinator.state.value.active)
        coordinator.acknowledge(coordinator.state.value.requestId, active = true)
        val token = illuminate.await()

        val restore = async { coordinator.restore(token) }
        yield()
        assertFalse(coordinator.state.value.active)
        coordinator.acknowledge(coordinator.state.value.requestId, active = false)
        assertEquals(
            ScreenFlashRestoreResult(restored = true, forced = false, warning = null),
            restore.await(),
        )
    }

    @Test
    fun `force restore never leaves the overlay active`() = runBlocking {
        val coordinator = ScreenFlashCoordinator()
        val illuminate = async { runCatching { coordinator.illuminate() } }
        yield()

        coordinator.forceRestore()

        assertFalse(coordinator.state.value.active)
        illuminate.await()
        Unit
    }

    @Test
    fun `restore acknowledgement timeout is forced and does not throw`() = runBlocking {
        val coordinator = ScreenFlashCoordinator(uiAckTimeoutMs = 25)
        val illuminate = async { coordinator.illuminate() }
        yield()
        coordinator.acknowledge(coordinator.state.value.requestId, active = true)
        val token = illuminate.await()

        val result = coordinator.restore(token)

        assertFalse(result.restored)
        assertTrue(result.forced)
        assertTrue(result.warning?.contains("Timed out") == true)
        assertFalse(coordinator.state.value.active)
    }

    @Test
    fun `illumination acknowledgement timeout is a technical failure not cancellation`() =
        runBlocking {
            val coordinator = ScreenFlashCoordinator(uiAckTimeoutMs = 25)

            val failure = runCatching { coordinator.illuminate() }.exceptionOrNull()

            assertTrue(failure is ScreenFlashAcknowledgementException)
            assertFalse(failure is kotlinx.coroutines.CancellationException)
            assertFalse(coordinator.state.value.active)
        }
}
