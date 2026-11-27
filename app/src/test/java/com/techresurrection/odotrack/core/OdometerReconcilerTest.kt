package com.techresurrection.odotrack.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OdometerReconcilerTest {
    @Test fun `spreads the real distance over trips in proportion`() {
        // Fill-ups at 91,323 and 91,527 (204 real miles); GPS saw 190.
        val trips = listOf(OdoTrip(1, 95.0), OdoTrip(2, 95.0))
        val r = OdometerReconciler.reconcile(91323.0, 91527.0, trips)
        assertFalse(r.scaleRejected)
        assertEquals(204.0 / 190.0, r.scale, 1e-9)
        assertEquals(91323.0, r.trips[0].startOdometer, 0.0)
        assertEquals(91425.0, r.trips[0].endOdometer, 0.05)
        assertEquals(r.trips[0].endOdometer, r.trips[1].startOdometer, 0.0)
        assertEquals(91527.0, r.trips[1].endOdometer, 0.0)
    }

    @Test fun `a big gap is reported instead of stretched`() {
        // Phone left at home for a 100-mile drive: real 300, GPS 200.
        val r = OdometerReconciler.reconcile(1000.0, 1300.0, listOf(OdoTrip(1, 200.0)))
        assertTrue(r.scaleRejected)
        assertEquals(1.0, r.scale, 0.0)
        assertEquals(1200.0, r.trips[0].endOdometer, 0.0)
    }

    @Test fun `no trips is fine`() {
        val r = OdometerReconciler.reconcile(1000.0, 1010.0, emptyList())
        assertTrue(r.trips.isEmpty())
        assertTrue(r.scaleRejected)
    }

    @Test fun `estimate chains from the last reading`() {
        assertEquals(99634.0 to 99652.4, OdometerReconciler.estimate(99634.0, 18.4))
    }
}
