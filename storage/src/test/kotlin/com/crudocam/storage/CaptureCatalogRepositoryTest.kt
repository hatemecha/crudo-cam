package com.crudocam.storage

import com.crudocam.core.SourceProvenance
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.crudocam.core.LensFacing

class CaptureCatalogRepositoryTest {
    @Test
    fun `insert update complete fail delete and persistence`() = runBlocking {
        val directory = Files.createTempDirectory("catalog-test").toFile()
        val repository = CaptureCatalogRepository(directory)
        repository.upsert(entry("one", CatalogCaptureStatus.QUEUED))
        repository.updateStatus("one", CatalogCaptureStatus.PROCESSING)
        repository.complete("one", "content://image/1", 4000, 3000)

        val reloaded = CaptureCatalogRepository(directory).entries()
        assertEquals(CatalogCaptureStatus.COMPLETED, reloaded.single().status)
        assertEquals("content://image/1", reloaded.single().mediaStoreUri)

        repository.fail("one", "pipeline")
        assertEquals("pipeline", repository.entry("one")?.error)
        repository.delete("one")
        assertNull(repository.entry("one"))
    }

    @Test
    fun `corrupt primary recovers from atomic backup`() = runBlocking {
        val directory = Files.createTempDirectory("catalog-corrupt").toFile()
        val repository = CaptureCatalogRepository(directory)
        repository.upsert(entry("one", CatalogCaptureStatus.QUEUED))
        repository.upsert(entry("two", CatalogCaptureStatus.QUEUED))

        directory.resolve("capture-catalog.json").writeText("{broken")

        val recovered = CaptureCatalogRepository(directory).entries()
        assertEquals(listOf("one"), recovered.map { it.captureId })
    }

    @Test
    fun `legacy catalog receives safe defaults for selfie and flash fields`() = runBlocking {
        val directory = Files.createTempDirectory("catalog-legacy").toFile()
        directory.resolve("capture-catalog.json").writeText(
            """{"schemaVersion":1,"entries":[{"captureId":"old","mediaStoreUri":null,"createdAtEpochMs":1,"provenance":"DEGRADED_YUV_OEM","previewReferencePath":null,"status":"COMPLETED"}]}""",
        )

        val old = CaptureCatalogRepository(directory).entries().single()

        assertEquals(LensFacing.BACK, old.lensFacing)
        assertEquals(false, old.outputMirrored)
    }

    private fun entry(id: String, status: CatalogCaptureStatus) = CaptureCatalogEntry(
        captureId = id,
        mediaStoreUri = null,
        createdAtEpochMs = 1L,
        provenance = SourceProvenance.OFFICIAL_RAW_SENSOR,
        previewReferencePath = "/preview/$id.jpg",
        status = status,
    )
}
