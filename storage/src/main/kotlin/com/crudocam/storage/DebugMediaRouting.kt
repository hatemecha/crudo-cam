package com.crudocam.storage

internal enum class DebugMediaCollection {
    DOWNLOADS,
}

internal data class DebugMediaRoute(
    val collection: DebugMediaCollection,
    val relativePath: String,
)

internal object DebugMediaRouting {
    fun forCapture(captureId: String): DebugMediaRoute {
        require(captureId.isNotBlank())
        require('/' !in captureId && '\\' !in captureId)
        return DebugMediaRoute(
            collection = DebugMediaCollection.DOWNLOADS,
            relativePath = "Download/CrudoCam/Debug/$captureId",
        )
    }
}
