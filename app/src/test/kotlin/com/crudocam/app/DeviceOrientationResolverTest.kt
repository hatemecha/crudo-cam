package com.crudocam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceOrientationResolverTest {
    @Test
    fun `maps physical quadrants to Camera2 display rotations`() {
        assertEquals(0, DeviceOrientationResolver.resolve(0, 180))
        assertEquals(270, DeviceOrientationResolver.resolve(90, 0))
        assertEquals(180, DeviceOrientationResolver.resolve(180, 0))
        assertEquals(90, DeviceOrientationResolver.resolve(270, 0))
        assertEquals(0, DeviceOrientationResolver.resolve(359, 180))
    }

    @Test
    fun `unknown orientation preserves the previous stable value`() {
        assertEquals(90, DeviceOrientationResolver.resolve(-1, 90))
    }
}
