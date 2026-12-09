package com.crudocam.camera

import com.crudocam.core.IntSize
import kotlin.math.ceil
import kotlin.math.min

data class MemorySafeRawSelection(
    val rawSize: IntSize,
    val outputScale: Int,
    val estimatedPeakBytes: Long,
)

object MemoryBudgetSelector {
    fun select(
        candidates: List<IntSize>,
        memoryClassMb: Int,
        outputMaxMegapixels: Double,
        emitDebugArtifacts: Boolean = false,
    ): MemorySafeRawSelection? {
        require(memoryClassMb > 0)
        require(outputMaxMegapixels > 0.0)
        val budget = (memoryClassMb * MEBIBYTE * MEMORY_BUDGET_FRACTION).toLong()

        return candidates
            .sortedByDescending { it.width.toLong() * it.height }
            .firstNotNullOfOrNull { size ->
                val rawPixels = size.width.toLong() * size.height
                val maximumOutputPixels = (outputMaxMegapixels * 1_000_000.0).toLong()
                val targetOutputPixels = min(rawPixels, maximumOutputPixels)
                val scale = ceil(kotlin.math.sqrt(rawPixels.toDouble() / targetOutputPixels))
                    .toInt()
                    .coerceAtLeast(1)
                val outputWidth = ceil(size.width.toDouble() / scale).toLong()
                val outputHeight = ceil(size.height.toDouble() / scale).toLong()
                val outputPixels = outputWidth * outputHeight
                val paddedRawRowBytes = align(size.width.toLong() * RAW_BYTES_PER_PIXEL, 64)
                val estimated = paddedRawRowBytes * size.height +
                    outputPixels * RGB_BYTES_PER_PIXEL +
                    outputPixels * BITMAP_BYTES_PER_PIXEL +
                    (outputPixels * JPEG_ESTIMATED_BYTES_PER_PIXEL).toLong() +
                    (if (emitDebugArtifacts) rawPixels * DEBUG_BYTES_PER_RAW_PIXEL else 0L) +
                    FIXED_MARGIN_BYTES
                if (estimated <= budget) MemorySafeRawSelection(size, scale, estimated) else null
            }
    }

    private const val MEMORY_BUDGET_FRACTION = 0.45
    private const val MEBIBYTE = 1024L * 1024L
    private const val RAW_BYTES_PER_PIXEL = 2L
    private const val RGB_BYTES_PER_PIXEL = 3L
    private const val BITMAP_BYTES_PER_PIXEL = 4L
    private const val JPEG_ESTIMATED_BYTES_PER_PIXEL = 1.5
    private const val DEBUG_BYTES_PER_RAW_PIXEL = 3L
    private const val FIXED_MARGIN_BYTES = 32L * MEBIBYTE

    private fun align(value: Long, alignment: Long): Long =
        ((value + alignment - 1) / alignment) * alignment
}
