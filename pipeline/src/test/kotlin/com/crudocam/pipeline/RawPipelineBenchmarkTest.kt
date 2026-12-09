package com.crudocam.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RawPipelineBenchmarkTest {
    @Test
    fun `benchmark smoke is deterministic and byte exact`() {
        val report = RawPipelineBenchmark.run("exact-rggb", warmup = 0, iterations = 1)

        assertEquals(0, report.differentChannels)
        assertEquals(0, report.maximumChannelError)
        assertEquals(report.reference.rgbSha256, report.optimized.rgbSha256)
        assertTrue(report.reference.p50Ms >= 0.0)
        assertTrue(report.optimized.p90Ms >= 0.0)
    }

    @Test
    fun `benchmark exposes generated exact 12MP and 48MP fixtures`() {
        assertEquals(
            setOf(
                "exact-rggb",
                "exact-gbrg-shading-scale2-mirror-90",
                "raw12mp-rggb",
                "raw48mp-gbrg",
            ),
            RawPipelineBenchmark.fixtures.map { it.name }.toSet(),
        )
    }
}
