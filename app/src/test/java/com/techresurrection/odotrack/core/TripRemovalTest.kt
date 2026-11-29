package com.techresurrection.odotrack.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TripRemovalTest {
    @Test fun `with no fill-up since, every later trip and the running odometer shift`() =
        assertEquals(TripRemoval.Plan(listOf(2L, 3L), shiftRunningOdometer = true),
            TripRemoval.plan(listOf(2L to 100L, 3L to 200L), nextFillUpMs = null))

    @Test fun `a fill-up after the trip stops the shift there`() =
        assertEquals(TripRemoval.Plan(listOf(2L), shiftRunningOdometer = false),
            TripRemoval.plan(listOf(2L to 100L, 3L to 200L), nextFillUpMs = 150L))

    @Test fun `nothing after it, only the running odometer shifts`() =
        assertEquals(TripRemoval.Plan(emptyList(), shiftRunningOdometer = true),
            TripRemoval.plan(emptyList(), nextFillUpMs = null))
}
