package com.crudocam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingCaptureMatcherTest {
    @Test
    fun `matches image first and result second only when timestamps are identical`() {
        val matcher = PendingCaptureMatcher<String, String>()

        assertNull(matcher.putImage(100, "image"))
        assertNull(matcher.putResult(101, "wrong-result"))
        assertEquals(
            CapturePair("image", "result"),
            matcher.putResult(100, "result"),
        )
    }

    @Test
    fun `matches result first and image second`() {
        val matcher = PendingCaptureMatcher<String, String>()

        assertNull(matcher.putResult(44, "result"))
        assertEquals(
            CapturePair("image", "result"),
            matcher.putImage(44, "image"),
        )
    }

    @Test
    fun `clear returns every unmatched object for deterministic cleanup`() {
        val matcher = PendingCaptureMatcher<String, String>()
        matcher.putImage(1, "image-1")
        matcher.putImage(2, "image-2")
        matcher.putResult(3, "result-3")

        val cleared = matcher.clear()

        assertEquals(listOf("image-1", "image-2"), cleared.images.sorted())
        assertEquals(listOf("result-3"), cleared.results)
    }
}

