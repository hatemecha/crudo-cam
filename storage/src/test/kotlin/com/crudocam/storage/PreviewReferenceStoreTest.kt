package com.crudocam.storage

import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewReferenceStoreTest {
    @Test
    fun `missing and deleted snapshots are handled`() {
        val directory = Files.createTempDirectory("preview-store").toFile()
        val store = PreviewReferenceStore(directory)

        assertFalse(store.fileFor("missing").exists())
        store.fileFor("capture").writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(store.fileFor("capture").exists())

        store.delete("capture")
        assertFalse(store.fileFor("capture").exists())
    }

    @Test
    fun `retention deletes only old private previews`() {
        val directory = Files.createTempDirectory("preview-retention").toFile()
        val store = PreviewReferenceStore(directory)
        val old = store.fileFor("old").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(1_000L)
        }
        val recent = store.fileFor("recent").apply {
            writeBytes(byteArrayOf(1, 2))
            setLastModified(5_000L)
        }

        val deleted = store.cleanupOlderThan(3_000L)

        assertEquals(setOf(old.absolutePath), deleted)
        assertFalse(old.exists())
        assertTrue(recent.exists())
        assertEquals(2L, store.totalBytes())
    }
}
