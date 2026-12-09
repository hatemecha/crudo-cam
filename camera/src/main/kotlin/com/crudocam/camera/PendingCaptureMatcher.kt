package com.crudocam.camera

data class CapturePair<I, R>(
    val image: I,
    val result: R,
)

data class UnmatchedCaptureObjects<I, R>(
    val images: List<I>,
    val results: List<R>,
)

class PendingCaptureMatcher<I, R> {
    private val images = linkedMapOf<Long, I>()
    private val results = linkedMapOf<Long, R>()

    @Synchronized
    fun putImage(timestampNs: Long, image: I): CapturePair<I, R>? {
        val result = results.remove(timestampNs)
        if (result != null) return CapturePair(image, result)
        images[timestampNs] = image
        return null
    }

    @Synchronized
    fun putResult(timestampNs: Long, result: R): CapturePair<I, R>? {
        val image = images.remove(timestampNs)
        if (image != null) return CapturePair(image, result)
        results[timestampNs] = result
        return null
    }

    @Synchronized
    fun clear(): UnmatchedCaptureObjects<I, R> {
        val unmatched = UnmatchedCaptureObjects(images.values.toList(), results.values.toList())
        images.clear()
        results.clear()
        return unmatched
    }
}

