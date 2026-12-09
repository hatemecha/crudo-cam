package com.crudocam.camera

import com.crudocam.core.ColorFilterArrangement
import org.junit.Assert.assertEquals
import org.junit.Test

class BlackLevelMappingTest {
    @Test
    fun `static and dynamic CFA order maps to canonical RGGB channels`() {
        val expectedByCfa = mapOf(
            ColorFilterArrangement.RGGB to listOf(10f, 20f, 30f, 40f),
            ColorFilterArrangement.GRBG to listOf(20f, 10f, 40f, 30f),
            ColorFilterArrangement.GBRG to listOf(30f, 10f, 40f, 20f),
            ColorFilterArrangement.BGGR to listOf(40f, 20f, 30f, 10f),
        )

        expectedByCfa.forEach { (cfa, expected) ->
            val dynamic = canonicalizeCfaChannels(listOf(10f, 20f, 30f, 40f), cfa)
            val static = canonicalizeCfaChannels(listOf(10, 20, 30, 40), cfa)

            assertEquals("$cfa dynamic", expected, dynamic)
            assertEquals("$cfa static", expected.map(Float::toInt), static)
        }
    }
}
