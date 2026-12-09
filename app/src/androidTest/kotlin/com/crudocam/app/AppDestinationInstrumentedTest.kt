package com.crudocam.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.crudocam.core.SourceProvenance
import com.crudocam.storage.GalleryPhoto
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDestinationInstrumentedTest {
    @Test
    fun viewerDestinationSurvivesRecreation() {
        val destination = AppDestination.Viewer(
            GalleryPhoto(
                id = 42L,
                uri = Uri.parse("content://media/external/images/media/42"),
                displayName = "CrudoCam_42.jpg",
                createdAtEpochSeconds = 123L,
                width = 4000,
                height = 3000,
                sizeBytes = 2_000_000L,
                mimeType = "image/jpeg",
                provenance = SourceProvenance.DEGRADED_YUV_OEM,
                captureId = "42",
                previewReferencePath = null,
            ),
        )

        assertEquals(destination, decodeAppDestination(encodeAppDestination(destination)))
    }
}
