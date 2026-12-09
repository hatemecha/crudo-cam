package com.crudocam.storage

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.core.graphics.createBitmap
import com.crudocam.core.CapabilityReport
import com.crudocam.core.CapabilityReportCodec
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class DebugBundleWriter(
    context: Context,
) {
    private val resolver = context.contentResolver
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = true
    }

    fun openDng(captureId: String): PendingMediaOutput =
        MediaStoreFiles.createPending(
            resolver = resolver,
            collection = debugCollection(captureId),
            displayName = "$captureId.dng",
            mimeType = "image/x-adobe-dng",
            relativePath = debugPath(captureId),
        )

    suspend fun saveDiagnostics(
        captureId: String,
        diagnostics: CaptureDiagnostics,
    ) = saveBytes(
        captureId = captureId,
        displayName = "$captureId.json",
        mimeType = "application/json",
        bytes = json.encodeToString(diagnostics).encodeToByteArray(),
    )

    suspend fun saveFailure(
        captureId: String,
        diagnostics: CaptureFailureDiagnostics,
    ) = saveBytes(
        captureId = captureId,
        displayName = "${captureId}_failure.json",
        mimeType = "application/json",
        bytes = json.encodeToString(diagnostics).encodeToByteArray(),
    )

    suspend fun saveYuvDiagnostics(
        captureId: String,
        diagnostics: YuvCaptureDiagnostics,
    ) = saveBytes(
        captureId = captureId,
        displayName = "${captureId}_yuv.json",
        mimeType = "application/json",
        bytes = json.encodeToString(diagnostics).encodeToByteArray(),
    )

    suspend fun saveYuvFailure(
        captureId: String,
        diagnostics: YuvCaptureFailureDiagnostics,
    ) = saveBytes(
        captureId = captureId,
        displayName = "${captureId}_yuv_failure.json",
        mimeType = "application/json",
        bytes = json.encodeToString(diagnostics).encodeToByteArray(),
    )

    suspend fun savePgm(
        captureId: String,
        pgm: ByteArray,
    ) = saveBytes(
        captureId = captureId,
        displayName = "${captureId}_normalized_bayer.pgm",
        mimeType = "image/x-portable-graymap",
        bytes = pgm,
    )

    suspend fun saveMosaicPng(
        captureId: String,
        grayscale: ByteArray,
        width: Int,
        height: Int,
    ) = withContext(Dispatchers.IO) {
        require(grayscale.size == width * height)
        val bitmap = createBitmap(width, height)
        try {
            val row = IntArray(width)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val value = grayscale[y * width + x].toInt() and 0xff
                    row[x] = (0xff shl 24) or (value shl 16) or (value shl 8) or value
                }
                bitmap.setPixels(row, 0, width, 0, y, width, 1)
            }
            val png = ByteArrayOutputStream().use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                stream.toByteArray()
            }
            saveBytes(
                captureId = captureId,
                displayName = "${captureId}_normalized_bayer.png",
                mimeType = "image/png",
                bytes = png,
            )
        } finally {
            bitmap.recycle()
        }
    }

    suspend fun exportCapabilityReport(report: CapabilityReport) = withContext(Dispatchers.IO) {
        val pending = MediaStoreFiles.createPending(
            resolver = resolver,
            collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            displayName = "CrudoCam_capabilities_${Build.MODEL}_${report.generatedAtEpochMs}.json",
            mimeType = "application/json",
            relativePath = "Download/CrudoCam",
        )
        try {
            pending.outputStream.write(CapabilityReportCodec.encode(report).encodeToByteArray())
            pending.publish()
            pending.uri
        } catch (failure: Throwable) {
            pending.abort()
            throw failure
        }
    }

    private suspend fun saveBytes(
        captureId: String,
        displayName: String,
        mimeType: String,
        bytes: ByteArray,
    ) = withContext(Dispatchers.IO) {
        val pending = MediaStoreFiles.createPending(
            resolver = resolver,
            collection = debugCollection(captureId),
            displayName = displayName,
            mimeType = mimeType,
            relativePath = debugPath(captureId),
        )
        try {
            pending.outputStream.write(bytes)
            pending.publish()
            pending.uri
        } catch (failure: Throwable) {
            pending.abort()
            throw failure
        }
    }

    private fun debugCollection(captureId: String) = when (
        DebugMediaRouting.forCapture(captureId).collection
    ) {
        DebugMediaCollection.DOWNLOADS -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
    }

    private fun debugPath(captureId: String): String =
        DebugMediaRouting.forCapture(captureId).relativePath
}
