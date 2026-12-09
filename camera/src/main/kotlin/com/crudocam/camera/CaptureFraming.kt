package com.crudocam.camera

import com.crudocam.core.IntRect
import kotlin.math.floor

internal object CaptureFraming {
    fun centerCrop(
        source: IntRect,
        targetAspectRatio: Double = 4.0 / 3.0,
        alignment: Int = 2,
    ): IntRect {
        require(source.width > 0 && source.height > 0)
        require(targetAspectRatio > 0.0)
        require(alignment > 0)
        val sourceRatio = source.width.toDouble() / source.height
        val targetWidth: Int
        val targetHeight: Int
        if (sourceRatio > targetAspectRatio) {
            targetHeight = source.height
            targetWidth = aligned(floor(targetHeight * targetAspectRatio).toInt(), alignment)
        } else {
            targetWidth = source.width
            targetHeight = aligned(floor(targetWidth / targetAspectRatio).toInt(), alignment)
        }
        val left = source.left + aligned((source.width - targetWidth) / 2, alignment)
        val top = source.top + aligned((source.height - targetHeight) / 2, alignment)
        return IntRect(left, top, left + targetWidth, top + targetHeight)
    }

    private fun aligned(value: Int, alignment: Int): Int =
        (value / alignment) * alignment
}
