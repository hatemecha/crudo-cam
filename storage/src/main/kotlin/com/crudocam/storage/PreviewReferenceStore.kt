package com.crudocam.storage

import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PreviewReferenceStore(
    private val directory: File,
) {
    init {
        directory.mkdirs()
    }

    fun fileFor(captureId: String): File {
        require(captureId.isNotBlank() && '/' !in captureId && '\\' !in captureId)
        return directory.resolve("$captureId.jpg")
    }

    suspend fun save(captureId: String, bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        val target = fileFor(captureId)
        val temporary = directory.resolve("$captureId.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 78, output))
                output.fd.sync()
            }
            if (target.exists()) target.delete()
            check(temporary.renameTo(target)) { "Unable to store preview reference" }
            target.absolutePath
        } finally {
            temporary.delete()
        }
    }

    fun delete(captureId: String): Boolean = fileFor(captureId).let { !it.exists() || it.delete() }

    fun deletePath(path: String?): Boolean {
        if (path == null) return true
        val target = File(path)
        val canonicalDirectory = directory.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (canonicalTarget.parentFile != canonicalDirectory) return false
        return !canonicalTarget.exists() || canonicalTarget.delete()
    }

    fun count(): Int = directory.listFiles { file -> file.extension == "jpg" }?.size ?: 0

    fun totalBytes(): Long =
        directory.listFiles { file -> file.extension == "jpg" }?.sumOf(File::length) ?: 0L

    fun cleanupOlderThan(cutoffEpochMs: Long): Set<String> {
        val deleted = mutableSetOf<String>()
        directory.listFiles { file -> file.extension == "jpg" }
            .orEmpty()
            .filter { it.lastModified() < cutoffEpochMs }
            .forEach { file ->
                if (file.delete()) deleted += file.absolutePath
            }
        return deleted
    }

    fun deleteAll(): Set<String> {
        val deleted = mutableSetOf<String>()
        directory.listFiles { file -> file.extension == "jpg" }
            .orEmpty()
            .forEach { file ->
                if (file.delete()) deleted += file.absolutePath
            }
        return deleted
    }
}
