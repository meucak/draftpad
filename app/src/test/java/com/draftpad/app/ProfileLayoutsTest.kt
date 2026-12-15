package com.draftpad.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileLayoutsTest {

    @Test
    fun allProfilesHaveValidClampedDefaultsAndDistinctLabels() {
        for (profile in ControlProfile.entries) {
            val items = ProfileLayouts.defaultLayout(profile)
            assertEquals(ControlId.entries.size, items.size)
            for (item in items) {
                assertTrue("cx out of bounds for $profile/${item.id}", item.cx in 0.05f..0.95f)
                assertTrue("cy out of bounds for $profile/${item.id}", item.cy in 0.05f..0.95f)
                assertTrue("scale out of bounds for $profile/${item.id}", item.scale in 0.55f..1.80f)
                assertTrue("aspect out of bounds for $profile/${item.id}", item.aspect in 0.60f..1.80f)
                assertTrue(ProfileLayouts.labelFor(profile, item.id).isNotBlank())
            }
        }
    }

    @Test
    fun flightProfileShowsStickyThrottleAndHorizontalRudder() {
        val flight = ProfileLayouts.defaultLayout(ControlProfile.FLIGHT)
        assertTrue(flight.first { it.id == ControlId.THROTTLE }.visible)
        assertTrue(flight.first { it.id == ControlId.RUDDER }.visible)
        assertTrue(flight.first { it.id == ControlId.AUX_1 }.visible)
        assertTrue(ProfileLayouts.isStickyTrigger(ControlProfile.FLIGHT, ControlId.THROTTLE))
        assertFalse(ProfileLayouts.isStickyTrigger(ControlProfile.FLIGHT, ControlId.R2))
    }

    @Test
    fun jsonRoundTripPreservesAndClampsCustomPositionsScaleAndAspect() {
        val custom = listOf(
            ControlLayoutItem(ControlId.THROTTLE, 0.12f, 0.55f, 1.45f, true, 1.30f),
            ControlLayoutItem(ControlId.RUDDER, 1.50f, -0.20f, 3.00f, false, 2.50f)
        )
        val json = ProfileLayouts.toJson(custom)
        val restored = ProfileLayouts.fromJson(json, ControlProfile.FLIGHT)
        assertEquals(ControlId.entries.size, restored.size)

        val thr = restored.first { it.id == ControlId.THROTTLE }
        assertEquals(0.12f, thr.cx, 1e-3f)
        assertEquals(0.55f, thr.cy, 1e-3f)
        assertEquals(1.45f, thr.scale, 1e-3f)
        assertEquals(1.30f, thr.aspect, 1e-3f)
        assertTrue(thr.visible)

        val rud = restored.first { it.id == ControlId.RUDDER }
        assertEquals(0.95f, rud.cx, 1e-3f)
        assertEquals(0.05f, rud.cy, 1e-3f)
        assertEquals(1.80f, rud.scale, 1e-3f)
        assertEquals(1.80f, rud.aspect, 1e-3f)
        assertFalse(rud.visible)
    }

    @Test
    fun invalidJsonSafelyFallsBackToProfileDefaults() {
        val fallback = ProfileLayouts.fromJson("{corrupt-json", ControlProfile.FLIGHT)
        assertEquals(ProfileLayouts.defaultLayout(ControlProfile.FLIGHT), fallback)
        val empty = ProfileLayouts.fromJson("", ControlProfile.FPS)
        assertEquals(ProfileLayouts.defaultLayout(ControlProfile.FPS), empty)
    }
}
