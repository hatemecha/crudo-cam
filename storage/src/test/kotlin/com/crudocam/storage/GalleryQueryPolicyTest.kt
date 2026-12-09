package com.crudocam.storage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryQueryPolicyTest {
    @Test
    fun `only CrudoCam Pictures paths are accepted`() {
        assertTrue(GalleryQueryPolicy.isCrudoCamPath("Pictures/CrudoCam/"))
        assertTrue(GalleryQueryPolicy.isCrudoCamPath("Pictures/CrudoCam"))
        assertFalse(GalleryQueryPolicy.isCrudoCamPath("Pictures/Camera/"))
        assertFalse(GalleryQueryPolicy.isCrudoCamPath("Pictures/CrudoCamExtra/"))
    }
}
