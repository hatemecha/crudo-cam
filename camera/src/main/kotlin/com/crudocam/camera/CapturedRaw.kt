package com.crudocam.camera

import com.crudocam.core.RawMetadata
import com.crudocam.core.RawPlane
import com.crudocam.core.StageTiming

data class CapturedRaw(
    val captureId: String,
    val plane: RawPlane,
    val metadata: RawMetadata,
    val dngWritten: Boolean,
    val timings: List<StageTiming>,
)
