package com.crudocam.app

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class FifoAcquisitionGateTest {
    @Test
    fun `later coroutine cannot overtake an earlier accepted capture`() = runBlocking {
        val gate = FifoAcquisitionGate()
        val order = mutableListOf<Long>()

        val later = async { gate.withTurn(1) { order += 1L } }
        val first = async { gate.withTurn(0) { order += 0L } }
        first.await()
        later.await()

        assertEquals(listOf(0L, 1L), order)
    }

    @Test
    fun `cancelling a waiting capture does not stall later captures`() = runBlocking {
        val gate = FifoAcquisitionGate()
        val order = mutableListOf<Long>()

        val cancelled = async { gate.withTurn(1) { order += 1L } }
        val later = async { gate.withTurn(2) { order += 2L } }
        yield()
        cancelled.cancelAndJoin()

        gate.withTurn(0) { order += 0L }
        later.await()

        assertEquals(listOf(0L, 2L), order)
    }

    @Test
    fun `abandoning a reserved sequence advances the queue`() = runBlocking {
        val gate = FifoAcquisitionGate()
        val order = mutableListOf<Long>()
        val later = async { gate.withTurn(1) { order += 1L } }
        yield()

        gate.abandon(0)
        later.await()

        assertEquals(listOf(1L), order)
    }
}
