package com.crudocam.camera

import com.crudocam.core.StageTiming
import com.crudocam.core.YuvFrame
import com.crudocam.core.YuvMetadata

data class CapturedYuv(
    val captureId: String,
    val frame: YuvFrame,
    val metadata: YuvMetadata,
    val timings: List<StageTiming>,
)
