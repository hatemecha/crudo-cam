package com.crudocam.storage

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore

internal object MediaStoreFiles {
    fun createPending(
        resolver: ContentResolver,
        collection: Uri,
        displayName: String,
        mimeType: String,
        relativePath: String,
    ): PendingMediaOutput {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(collection, values)) {
            "MediaStore rejected $displayName"
        }
        val stream = resolver.openOutputStream(uri, "w")
        if (stream == null) {
            resolver.delete(uri, null, null)
            error("Unable to open MediaStore output for $uri")
        }
        return PendingMediaOutput(uri, stream, resolver)
    }
}
