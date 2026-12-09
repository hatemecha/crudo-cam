package com.crudocam.app

import android.net.Uri
import com.crudocam.core.CameraEndpoint
import com.crudocam.core.IntSize
import com.crudocam.core.SourceProvenance
import com.crudocam.core.UserFlashMode

data class OpenedCameraInfo(
    val previewSize: IntSize,
    val captureSize: IntSize,
    val estimatedPeakBytes: Long,
    val provenance: SourceProvenance,
)

data class PreviewStorageStats(
    val count: Int,
    val bytes: Long,
)

sealed interface CaptureUiState {
    data object PermissionRequired : CaptureUiState
    data object Scanning : CaptureUiState

    data class Ready(
        val endpoint: CameraEndpoint,
        val frontEndpoint: CameraEndpoint? = null,
        val backEndpoint: CameraEndpoint? = null,
        val flashMode: UserFlashMode = UserFlashMode.OFF,
        val aspectRatio: CaptureAspectRatio = CaptureAspectRatio.FOUR_THREE,
        val opened: OpenedCameraInfo? = null,
        val previewGeneration: Int = 0,
        val lastPhotoUri: Uri? = null,
        val recentJobs: List<CaptureJobUi> = emptyList(),
        val transientMessage: String? = null,
    ) : CaptureUiState

    data class Error(
        val message: String,
        val canRetry: Boolean = true,
    ) : CaptureUiState
}
