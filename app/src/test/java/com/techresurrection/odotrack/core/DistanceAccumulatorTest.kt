package com.techresurrection.odotrack.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DistanceAccumulatorTest {
    @Test fun `adds real movement and skips jitter, bad fixes and teleports`() {
        val acc = DistanceAccumulator()
        assertTrue(acc.add(LatLng(42.9000, -87.9900), 8f, 0))
        assertFalse("jitter under 10 m", acc.add(LatLng(42.90003, -87.9900), 8f, 5_000))
        assertFalse("poor accuracy", acc.add(LatLng(42.9100, -87.9900), 120f, 10_000))
        assertTrue(acc.add(LatLng(42.9100, -87.9900), 8f, 60_000)) // ~1.11 km in 60 s
        assertFalse("impossible speed", acc.add(LatLng(43.5, -87.99), 8f, 61_000))
        assertEquals(1112.0, acc.meters, 5.0)
        assertEquals(acc.meters / METERS_PER_MILE, acc.miles, 1e-9)
    }
}
