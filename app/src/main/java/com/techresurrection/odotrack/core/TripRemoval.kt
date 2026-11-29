package com.techresurrection.odotrack.core

/**
 * Taking a trip out of your car's odometer chain (a work vehicle, or a car that
 * isn't yours). The trips logged after it were chained on top of its miles, so they
 * move down by that much, but only up to the next fill-up: a fill-up is a real
 * odometer reading, so the trips after it are already lined up with the dash.
 */
object TripRemoval {
    /** [tripIds]: later trips to shift down. [shiftRunningOdometer]: whether the app's running odometer moves too. */
    data class Plan(val tripIds: List<Long>, val shiftRunningOdometer: Boolean)

    /** [laterTrips] are (id, startMs) of own-car trips that started after the removed one ended. */
    fun plan(laterTrips: List<Pair<Long, Long>>, nextFillUpMs: Long?): Plan {
        val before = if (nextFillUpMs == null) laterTrips else laterTrips.filter { it.second < nextFillUpMs }
        return Plan(before.map { it.first }, shiftRunningOdometer = nextFillUpMs == null)
    }
}
