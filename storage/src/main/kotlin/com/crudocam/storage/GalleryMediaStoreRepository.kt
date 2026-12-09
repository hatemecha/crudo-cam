package com.crudocam.storage

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.crudocam.core.SourceProvenance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class GalleryPhoto(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val createdAtEpochSeconds: Long,
    val width: Int?,
    val height: Int?,
    val sizeBytes: Long?,
    val mimeType: String,
    val provenance: SourceProvenance?,
    val captureId: String?,
    val previewReferencePath: String?,
)

object GalleryQueryPolicy {
    const val RELATIVE_PATH = "Pictures/CrudoCam"

    fun isCrudoCamPath(path: String?): Boolean =
        path?.trimEnd('/') == RELATIVE_PATH
}

class GalleryMediaStoreRepository(
    context: Context,
    private val catalog: CaptureCatalogRepository,
    private val previewReferences: PreviewReferenceStore,
) {
    private val resolver = context.contentResolver

    suspend fun photos(): List<GalleryPhoto> = withContext(Dispatchers.IO) {
        val catalogByUri = catalog.entries()
            .filter { it.mediaStoreUri != null }
            .associateBy { it.mediaStoreUri }
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.RELATIVE_PATH,
        )
        val result = mutableListOf<GalleryPhoto>()
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            "${MediaStore.Images.Media.RELATIVE_PATH} IN (?, ?)",
            arrayOf(GalleryQueryPolicy.RELATIVE_PATH, "${GalleryQueryPolicy.RELATIVE_PATH}/"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC",
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val dateIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val widthIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
            val heightIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
            val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val mimeIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
            val pathIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
            while (cursor.moveToNext()) {
                if (!GalleryQueryPolicy.isCrudoCamPath(cursor.getString(pathIndex))) continue
                val id = cursor.getLong(idIndex)
                val uri = ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    id,
                )
                val entry = catalogByUri[uri.toString()]
                result += GalleryPhoto(
                    id = id,
                    uri = uri,
                    displayName = cursor.getString(nameIndex) ?: "CrudoCam_$id.jpg",
                    createdAtEpochSeconds = cursor.getLong(dateIndex),
                    width = cursor.getInt(widthIndex).takeIf { it > 0 },
                    height = cursor.getInt(heightIndex).takeIf { it > 0 },
                    sizeBytes = cursor.getLong(sizeIndex).takeIf { it >= 0L },
                    mimeType = cursor.getString(mimeIndex) ?: "image/jpeg",
                    provenance = entry?.provenance,
                    captureId = entry?.captureId,
                    previewReferencePath = entry?.previewReferencePath,
                )
            }
        }
        result
    }

    suspend fun delete(photo: GalleryPhoto): Boolean = withContext(Dispatchers.IO) {
        val deleted = resolver.delete(photo.uri, null, null) > 0
        if (deleted) {
            photo.captureId?.let { catalog.delete(it) }
            previewReferences.deletePath(photo.previewReferencePath)
        }
        deleted
    }

    suspend fun reconcileCatalog(): Int = withContext(Dispatchers.IO) {
        val available = photos().mapTo(mutableSetOf()) { it.uri.toString() }
        val entries = catalog.entries()
        val kept = entries.filter { it.mediaStoreUri == null || it.mediaStoreUri in available }
        catalog.replace(kept)
        entries.size - kept.size
    }
}
