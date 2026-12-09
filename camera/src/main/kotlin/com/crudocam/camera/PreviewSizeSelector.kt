package com.crudocam.camera

import com.crudocam.core.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object PreviewSizeSelector {
    fun select(
        candidates: List<IntSize>,
        viewSize: IntSize,
        maximumLongEdge: Int = 1920,
        maximumShortEdge: Int = 1080,
    ): IntSize {
        require(candidates.isNotEmpty()) { "The camera exposes no preview sizes" }
        require(viewSize.width > 0 && viewSize.height > 0)
        val targetRatio = max(viewSize.width, viewSize.height).toDouble() /
            min(viewSize.width, viewSize.height)
        val bounded = candidates.filter {
            max(it.width, it.height) <= maximumLongEdge &&
                min(it.width, it.height) <= maximumShortEdge
        }
        val pool = bounded.ifEmpty {
            listOf(candidates.minBy { it.width.toLong() * it.height })
        }
        return pool.minWith(
            compareBy<IntSize> {
                abs(max(it.width, it.height).toDouble() / min(it.width, it.height) - targetRatio)
            }.thenByDescending { it.width.toLong() * it.height },
        )
    }
}
