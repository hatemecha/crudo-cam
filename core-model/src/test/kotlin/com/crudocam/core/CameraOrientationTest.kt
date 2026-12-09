package com.crudocam.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraOrientationTest {
    @Test
    fun `back rotation follows Android Camera2 formula`() {
        assertEquals(90, CameraOrientation.relativeRotation(90, 0, LensFacing.BACK))
        assertEquals(180, CameraOrientation.relativeRotation(90, 90, LensFacing.BACK))
        assertEquals(270, CameraOrientation.relativeRotation(90, 180, LensFacing.BACK))
        assertEquals(0, CameraOrientation.relativeRotation(90, 270, LensFacing.BACK))
    }

    @Test
    fun `front rotation follows Android Camera2 formula`() {
        assertEquals(90, CameraOrientation.relativeRotation(90, 0, LensFacing.FRONT))
        assertEquals(0, CameraOrientation.relativeRotation(90, 90, LensFacing.FRONT))
        assertEquals(270, CameraOrientation.relativeRotation(90, 180, LensFacing.FRONT))
        assertEquals(180, CameraOrientation.relativeRotation(90, 270, LensFacing.FRONT))
    }

    @Test
    fun `sensor 270 supports every display rotation`() {
        assertEquals(270, CameraOrientation.relativeRotation(270, 0, LensFacing.BACK))
        assertEquals(0, CameraOrientation.relativeRotation(270, 90, LensFacing.BACK))
        assertEquals(90, CameraOrientation.relativeRotation(270, 180, LensFacing.BACK))
        assertEquals(180, CameraOrientation.relativeRotation(270, 270, LensFacing.BACK))
        assertEquals(270, CameraOrientation.relativeRotation(270, 0, LensFacing.FRONT))
        assertEquals(180, CameraOrientation.relativeRotation(270, 90, LensFacing.FRONT))
        assertEquals(90, CameraOrientation.relativeRotation(270, 180, LensFacing.FRONT))
        assertEquals(0, CameraOrientation.relativeRotation(270, 270, LensFacing.FRONT))
    }

    @Test
    fun `only front preview is mirrored`() {
        assertTrue(CameraOrientation.shouldMirrorPreview(LensFacing.FRONT))
        assertFalse(CameraOrientation.shouldMirrorPreview(LensFacing.BACK))
        assertFalse(CameraOrientation.shouldMirrorPreview(LensFacing.EXTERNAL))
    }
}
