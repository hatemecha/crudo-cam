package com.crudocam.storage

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

class PendingMediaOutput internal constructor(
    val uri: Uri,
    val outputStream: OutputStream,
    private val resolver: ContentResolver,
) : AutoCloseable {
    private val finished = AtomicBoolean(false)

    @Synchronized
    fun publish() {
        if (finished.get()) return
        outputStream.close()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        check(resolver.update(uri, values, null, null) == 1) {
            "Unable to publish pending media $uri"
        }
        finished.set(true)
    }

    @Synchronized
    fun abort() {
        if (!finished.compareAndSet(false, true)) return
        runCatching { outputStream.close() }
        resolver.delete(uri, null, null)
    }

    override fun close() {
        abort()
    }
}
