package com.crudocam.camera

internal data class ThreeACycleBoundary(
    val frameNumber: Long,
    val sensorTimestampNs: Long?,
)

internal object ThreeAFrameGate {
    fun isAfterBoundary(
        frameNumber: Long,
        sensorTimestampNs: Long?,
        boundary: ThreeACycleBoundary,
    ): Boolean {
        if (frameNumber <= boundary.frameNumber) return false
        return boundary.sensorTimestampNs == null ||
            sensorTimestampNs != null && sensorTimestampNs > boundary.sensorTimestampNs
    }
}
