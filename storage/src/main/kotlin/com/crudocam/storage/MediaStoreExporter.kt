package com.crudocam.storage

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.crudocam.core.RawMetadata
import com.crudocam.core.YuvMetadata
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class CaptureCoordinates(val latitude: Double, val longitude: Double)

class MediaStoreExporter(
    context: Context,
) {
    private val resolver = context.contentResolver

    fun latestJpeg(): Uri? {
        val projection = arrayOf(MediaStore.Images.Media._ID)
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} IN (?, ?)"
        val arguments = arrayOf("Pictures/CrudoCam", "Pictures/CrudoCam/")
        return resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            arguments,
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            Uri.withAppendedPath(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                cursor.getLong(0).toString(),
            )
        }
    }

    suspend fun saveJpeg(
        captureId: String,
        jpeg: EncodedJpeg,
        rawSha256: String,
        metadata: RawMetadata,
        coordinates: CaptureCoordinates? = null,
    ): Uri = withContext(Dispatchers.IO) {
        saveJpegInternal(
            captureId = captureId,
            jpeg = jpeg,
            software = "CrudoCam minimal RAW pipeline",
            description =
                "Generated from ${metadata.provenance}; sourceSha256=$rawSha256; " +
                    "jpegSha256=${jpeg.sha256}",
            iso = metadata.iso,
            exposureTimeNs = metadata.exposureTimeNs,
            focalLengthMm = metadata.focalLengthMm,
            flashFired = metadata.flashFired,
            coordinates = coordinates,
        )
    }

    suspend fun saveYuvJpeg(
        captureId: String,
        jpeg: EncodedJpeg,
        sourceSha256: String,
        metadata: YuvMetadata,
        coordinates: CaptureCoordinates? = null,
    ): Uri = withContext(Dispatchers.IO) {
        saveJpegInternal(
            captureId = captureId,
            jpeg = jpeg,
            software = "CrudoCam V1 compatible YUV pipeline",
            description =
                "${metadata.provenance}: pixels passed through the manufacturer ISP; " +
                    "yuvSha256=$sourceSha256; jpegSha256=${jpeg.sha256}",
            iso = metadata.iso,
            exposureTimeNs = metadata.exposureTimeNs,
            focalLengthMm = metadata.focalLengthMm,
            flashFired = metadata.flashFired,
            coordinates = coordinates,
        )
    }

    private fun saveJpegInternal(
        captureId: String,
        jpeg: EncodedJpeg,
        software: String,
        description: String,
        iso: Int?,
        exposureTimeNs: Long?,
        focalLengthMm: Float?,
        flashFired: Boolean?,
        coordinates: CaptureCoordinates?,
    ): Uri {
        val pending = MediaStoreFiles.createPending(
            resolver = resolver,
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            displayName = "CrudoCam_$captureId.jpg",
            mimeType = "image/jpeg",
            relativePath = "Pictures/CrudoCam",
        )
        try {
            pending.outputStream.write(jpeg.bytes)
            pending.outputStream.flush()
            pending.outputStream.close()
            writeExif(
                uri = pending.uri,
                software = software,
                description = description,
                iso = iso,
                exposureTimeNs = exposureTimeNs,
                focalLengthMm = focalLengthMm,
                flashFired = flashFired,
                coordinates = coordinates,
            )
            pending.publish()
            return pending.uri
        } catch (failure: Throwable) {
            pending.abort()
            throw failure
        }
    }

    private fun writeExif(
        uri: Uri,
        software: String,
        description: String,
        iso: Int?,
        exposureTimeNs: Long?,
        focalLengthMm: Float?,
        flashFired: Boolean?,
        coordinates: CaptureCoordinates?,
    ) {
        resolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
            val exif = ExifInterface(descriptor.fileDescriptor)
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
            exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, software)
            exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, description)
            exif.setAttribute(
                ExifInterface.TAG_DATETIME_ORIGINAL,
                SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date()),
            )
            iso?.let {
                exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString())
            }
            exposureTimeNs?.let {
                exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (it / 1_000_000_000.0).toString())
            }
            focalLengthMm?.let {
                exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(it * 1000).toInt()}/1000")
            }
            flashFired?.let {
                exif.setAttribute(ExifInterface.TAG_FLASH, if (it) "1" else "0")
            }
            coordinates?.let { exif.setLatLong(it.latitude, it.longitude) }
            exif.saveAttributes()
        } ?: error("Unable to reopen JPEG for EXIF")
    }
}
