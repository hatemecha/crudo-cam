package com.crudocam.app

/**
 * Converts OrientationEventListener's clockwise physical angle into the equivalent
 * display rotation used by the Camera2 sensor-orientation formula.
 */
object DeviceOrientationResolver {
    fun resolve(physicalAngleDegrees: Int, previousRotationDegrees: Int): Int {
        if (physicalAngleDegrees !in 0..359) return previousRotationDegrees
        return when (physicalAngleDegrees) {
            in 45..134 -> 270
            in 135..224 -> 180
            in 225..314 -> 90
            else -> 0
        }
    }
}
