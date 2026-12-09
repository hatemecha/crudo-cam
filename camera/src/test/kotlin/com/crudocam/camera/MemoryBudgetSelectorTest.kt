package com.crudocam.camera

import com.crudocam.core.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoryBudgetSelectorTest {
    @Test
    fun `selects the largest RAW size that remains under forty five percent of memory class`() {
        val selected = MemoryBudgetSelector.select(
            candidates = listOf(IntSize(8000, 6000), IntSize(4000, 3000), IntSize(2000, 1500)),
            memoryClassMb = 384,
            outputMaxMegapixels = 12.0,
        )

        assertEquals(IntSize(4000, 3000), selected!!.rawSize)
        assertEquals(1, selected.outputScale)
    }

    @Test
    fun `returns no selection when even the smallest RAW cannot fit`() {
        val selected = MemoryBudgetSelector.select(
            candidates = listOf(IntSize(8000, 6000)),
            memoryClassMb = 64,
            outputMaxMegapixels = 12.0,
        )

        assertNull(selected)
    }
}
