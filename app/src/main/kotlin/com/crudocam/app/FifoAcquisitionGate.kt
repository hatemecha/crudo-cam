package com.crudocam.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FifoAcquisitionGate {
    private val mutex = Mutex()
    private val waiting = mutableMapOf<Long, CompletableDeferred<Unit>>()
    private val skipped = mutableSetOf<Long>()
    private var nextSequence = 0L

    suspend fun <T> withTurn(sequence: Long, block: suspend () -> T): T {
        val turn = mutex.withLock {
            if (sequence == nextSequence) null
            else CompletableDeferred<Unit>().also { waiting[sequence] = it }
        }
        try {
            turn?.await()
        } catch (cancellation: CancellationException) {
            mutex.withLock {
                waiting.remove(sequence)
                if (sequence >= nextSequence) {
                    skipped += sequence
                    advanceAndWakeIfNeeded()
                }
            }
            throw cancellation
        }
        return try {
            block()
        } finally {
            mutex.withLock {
                if (sequence == nextSequence) nextSequence++
                advanceAndWakeIfNeeded()
            }
        }
    }

    suspend fun abandon(sequence: Long) {
        mutex.withLock {
            waiting.remove(sequence)
            if (sequence >= nextSequence) {
                skipped += sequence
                advanceAndWakeIfNeeded()
            }
        }
    }

    private fun advanceAndWakeIfNeeded() {
        while (skipped.remove(nextSequence)) nextSequence++
        waiting.remove(nextSequence)?.complete(Unit)
    }
}
