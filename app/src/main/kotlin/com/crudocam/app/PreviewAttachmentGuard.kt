package com.crudocam.app

internal data class CameraLayerPolicy(
    val composePreview: Boolean,
    val showControlsAndGuides: Boolean,
    val showScreenFlashOverlay: Boolean,
)

internal fun cameraLayerPolicy(ready: Boolean, screenFlashActive: Boolean) = CameraLayerPolicy(
    composePreview = ready,
    showControlsAndGuides = ready && !screenFlashActive,
    showScreenFlashOverlay = screenFlashActive,
)

internal enum class CameraSideControl { GALLERY, SWITCH_CAMERA }

internal fun cameraSideOrder(leftHanded: Boolean): List<CameraSideControl> =
    if (leftHanded) {
        listOf(CameraSideControl.SWITCH_CAMERA, CameraSideControl.GALLERY)
    } else {
        listOf(CameraSideControl.GALLERY, CameraSideControl.SWITCH_CAMERA)
    }

internal class PreviewAttachmentGuard {
    private var active: Any? = null

    fun attach(token: Any) {
        active = token
    }

    fun detach(token: Any): Boolean {
        if (active !== token) return false
        active = null
        return true
    }

    fun clear() {
        active = null
    }
}
