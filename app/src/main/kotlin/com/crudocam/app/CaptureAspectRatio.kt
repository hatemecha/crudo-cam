package com.crudocam.app

enum class CaptureAspectRatio(
    val label: String,
    val sensorRatio: Double?,
) {
    FOUR_THREE("4:3", 4.0 / 3.0),
}
