package com.crudocam.app

import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CancellationResultTest {
    @Test(expected = CancellationException::class)
    fun `composition cancellation is never converted into a visible failure`() {
        runBlocking {
            resultUnlessCancelled<String> {
                throw CancellationException("The coroutine scope left the composition")
            }
        }
    }

    @Test
    fun `ordinary failures remain available to the UI`() = runBlocking {
        val result = resultUnlessCancelled<String> { error("MediaStore unavailable") }

        assertEquals("MediaStore unavailable", result.exceptionOrNull()?.message)
    }
}
