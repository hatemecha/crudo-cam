package com.crudocam.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DebugMediaRoutingTest {
    @Test
    fun `debug bundle uses Downloads instead of the image collection`() {
        val route = DebugMediaRouting.forCapture("20260727_164722_561")

        assertEquals(DebugMediaCollection.DOWNLOADS, route.collection)
        assertEquals(
            "Download/CrudoCam/Debug/20260727_164722_561",
            route.relativePath,
        )
    }

    @Test
    fun `capture id cannot escape its debug directory`() {
        assertThrows(IllegalArgumentException::class.java) {
            DebugMediaRouting.forCapture("../other")
        }
    }
}
