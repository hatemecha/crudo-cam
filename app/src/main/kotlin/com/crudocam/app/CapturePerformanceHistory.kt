package com.crudocam.app

import com.crudocam.core.LensFacing
import kotlin.math.ceil

internal data class CapturePerformanceSample(
    val format: String,
    val facing: LensFacing,
    val width: Int,
    val height: Int,
    val totalMs: Double,
)

internal class CapturePerformanceHistory(
    private val maximumSamples: Int = 32,
) {
    private val samples = ArrayDeque<CapturePerformanceSample>()

    init {
        require(maximumSamples > 0)
    }

    @Synchronized
    fun record(sample: CapturePerformanceSample) {
        samples += sample
        while (samples.size > maximumSamples) samples.removeFirst()
    }

    @Synchronized
    fun summaryLines(): List<String> = samples
        .groupBy { "${it.format}/${it.facing}/${it.width}x${it.height}" }
        .map { (key, group) ->
            val values = group.map(CapturePerformanceSample::totalMs).sorted()
            "performance=$key,n=${values.size}," +
                "p50=${"%.1f".formatUs(percentile(values, 0.50))}ms," +
                "p90=${"%.1f".formatUs(percentile(values, 0.90))}ms," +
                "max=${"%.1f".formatUs(values.last())}ms"
        }
        .sorted()

    private fun percentile(sorted: List<Double>, value: Double): Double =
        sorted[(ceil(sorted.size * value).toInt() - 1).coerceIn(sorted.indices)]
}

private fun String.formatUs(value: Double): String =
    String.format(java.util.Locale.US, this, value)
