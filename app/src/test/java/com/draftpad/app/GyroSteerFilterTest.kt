package com.draftpad.app.hid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroSteerFilterTest {

    @Test
    fun deadzoneZeroesSmallTiltAndSymmetryMatches() {
        val filter = GyroSteerFilter(maxAngleDeg = 35f, deadzoneDeg = 2.5f, alpha = 1.0f)
        // First reading sets zero reference
        assertEquals(0f, filter.updateFromTiltDeg(10f), 1e-4f)
        // Within deadzone
        assertEquals(0f, filter.updateFromTiltDeg(12f), 1e-4f)
        // Positive vs negative tilt symmetry
        val pos = filter.updateFromTiltDeg(28.75f)
        val neg = filter.updateFromTiltDeg(-8.75f)
        assertEquals(pos, -neg, 1e-4f)
        assertTrue(pos > 0.4f)
    }

    @Test
    fun recenterZeroesCurrentOrientationAndClampsAtMaxAngle() {
        val filter = GyroSteerFilter(maxAngleDeg = 35f, deadzoneDeg = 2.5f, alpha = 1.0f)
        filter.updateFromTiltDeg(0f)
        filter.updateFromTiltDeg(20f)
        filter.recenter()
        assertEquals(0f, filter.updateFromTiltDeg(20f), 1e-4f)
        assertEquals(1f, filter.updateFromTiltDeg(70f), 1e-4f)
        assertEquals(-1f, filter.updateFromTiltDeg(-30f), 1e-4f)
    }
}
