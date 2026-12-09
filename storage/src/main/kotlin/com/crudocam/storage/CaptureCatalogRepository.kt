package com.crudocam.storage

import com.crudocam.core.SourceProvenance
import com.crudocam.core.FlashSource
import com.crudocam.core.LensFacing
import com.crudocam.core.UserFlashMode
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class CatalogCaptureStatus {
    QUEUED,
    ACQUIRING,
    PROCESSING,
    SAVING,
    COMPLETED,
    CANCELLED,
    FAILED,
}

@Serializable
data class CaptureCatalogEntry(
    val captureId: String,
    val mediaStoreUri: String?,
    val createdAtEpochMs: Long,
    val provenance: SourceProvenance,
    val previewReferencePath: String?,
    val status: CatalogCaptureStatus,
    val width: Int? = null,
    val height: Int? = null,
    val error: String? = null,
    val lensFacing: LensFacing = LensFacing.BACK,
    val flashModeRequested: UserFlashMode = UserFlashMode.OFF,
    val flashSource: FlashSource = FlashSource.NONE,
    val flashFired: Boolean? = null,
    val outputMirrored: Boolean = false,
)

@Serializable
private data class CaptureCatalogFile(
    val schemaVersion: Int = 2,
    val entries: List<CaptureCatalogEntry> = emptyList(),
)

class CaptureCatalogRepository(
    directory: File,
) {
    private val primary = directory.resolve("capture-catalog.json")
    private val temporary = directory.resolve("capture-catalog.json.tmp")
    private val backup = directory.resolve("capture-catalog.json.bak")
    private val mutex = Mutex()
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    init {
        directory.mkdirs()
    }

    suspend fun entries(): List<CaptureCatalogEntry> = withContext(Dispatchers.IO) {
        mutex.withLock { readUnlocked() }
    }

    suspend fun entry(captureId: String): CaptureCatalogEntry? =
        withContext(Dispatchers.IO) {
            mutex.withLock { readUnlocked().firstOrNull { it.captureId == captureId } }
        }

    suspend fun upsert(entry: CaptureCatalogEntry) = mutate { entries ->
        entries.filterNot { it.captureId == entry.captureId } + entry
    }

    suspend fun updateStatus(captureId: String, status: CatalogCaptureStatus) = mutate { entries ->
        entries.map { if (it.captureId == captureId) it.copy(status = status, error = null) else it }
    }

    suspend fun complete(
        captureId: String,
        uri: String,
        width: Int?,
        height: Int?,
        flashFired: Boolean? = null,
    ) =
        mutate { entries ->
            entries.map {
                if (it.captureId == captureId) {
                    it.copy(
                        mediaStoreUri = uri,
                        status = CatalogCaptureStatus.COMPLETED,
                        width = width,
                        height = height,
                        flashFired = flashFired,
                        error = null,
                    )
                } else {
                    it
                }
            }
        }

    suspend fun fail(captureId: String, error: String) = mutate { entries ->
        entries.map {
            if (it.captureId == captureId) {
                it.copy(status = CatalogCaptureStatus.FAILED, error = error)
            } else {
                it
            }
        }
    }

    suspend fun cancel(captureId: String, reason: String) = mutate { entries ->
        entries.map {
            if (it.captureId == captureId) {
                it.copy(status = CatalogCaptureStatus.CANCELLED, error = reason)
            } else {
                it
            }
        }
    }

    suspend fun delete(captureId: String) = mutate { entries ->
        entries.filterNot { it.captureId == captureId }
    }

    suspend fun clearPreviewReferences(paths: Set<String>? = null) = mutate { entries ->
        entries.map { entry ->
            if (
                entry.previewReferencePath != null &&
                (paths == null || entry.previewReferencePath in paths)
            ) {
                entry.copy(previewReferencePath = null)
            } else {
                entry
            }
        }
    }

    suspend fun replace(entries: List<CaptureCatalogEntry>) = withContext(Dispatchers.IO) {
        mutex.withLock { writeUnlocked(entries) }
    }

    private suspend fun mutate(transform: (List<CaptureCatalogEntry>) -> List<CaptureCatalogEntry>) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                writeUnlocked(transform(readUnlocked()))
            }
        }
    }

    private fun readUnlocked(): List<CaptureCatalogEntry> {
        val candidates = listOf(primary, backup)
        for (candidate in candidates) {
            val parsed = runCatching {
                if (!candidate.isFile) null
                else json.decodeFromString<CaptureCatalogFile>(candidate.readText()).entries
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return emptyList()
    }

    private fun writeUnlocked(entries: List<CaptureCatalogEntry>) {
        temporary.writeText(json.encodeToString(CaptureCatalogFile(entries = entries)))
        if (primary.exists()) {
            if (backup.exists()) backup.delete()
            check(primary.renameTo(backup)) { "Unable to back up capture catalog" }
        }
        if (!temporary.renameTo(primary)) {
            backup.takeIf(File::exists)?.renameTo(primary)
            error("Unable to atomically replace capture catalog")
        }
    }
}
