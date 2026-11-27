package com.techresurrection.odotrack.core

import kotlin.math.round

/** One own-car trip as the reconciler sees it, in the order it was driven. */
data class OdoTrip(val id: Long, val gpsMiles: Double)

data class OdoReading(val id: Long, val startOdometer: Double, val endOdometer: Double)

data class Reconciliation(
    val trips: List<OdoReading>,
    /** Real miles divided by GPS miles. 1.0 means GPS was spot on. */
    val scale: Double,
    /** True when the gap was too big to trust a scale (phone left at home, missed trips). */
    val scaleRejected: Boolean,
)

/**
 * Between two real odometer readings (fill-ups), GPS distances are only estimates.
 * Spread the real distance over the trips in proportion to their GPS miles, so each
 * trip's start/end odometer lines up with the readings at both ends.
 *
 * If the real distance is far from the GPS total (outside [minScale]..[maxScale]),
 * something was missed, so the GPS miles are kept as-is and the trips are just
 * chained from the first reading. The gap is reported, not hidden.
 */
object OdometerReconciler {
    const val MIN_SCALE = 0.85
    const val MAX_SCALE = 1.20

    fun reconcile(
        startOdometer: Double,
        endOdometer: Double,
        trips: List<OdoTrip>,
        minScale: Double = MIN_SCALE,
        maxScale: Double = MAX_SCALE,
    ): Reconciliation {
        val gpsTotal = trips.sumOf { it.gpsMiles }
        val real = endOdometer - startOdometer
        var scale = if (gpsTotal > 0) real / gpsTotal else 1.0
        val rejected = gpsTotal <= 0 || scale < minScale || scale > maxScale
        if (rejected) scale = 1.0

        var odo = startOdometer
        val out = trips.map { t ->
            val start = odo
            odo += t.gpsMiles * scale
            OdoReading(t.id, round1(start), round1(odo))
        }
        // Make the last trip land exactly on the real reading, absorbing rounding.
        val fixed = if (!rejected && out.isNotEmpty()) {
            out.dropLast(1) + out.last().copy(endOdometer = round1(endOdometer))
        } else out
        return Reconciliation(fixed, scale, rejected)
    }

    /** Estimate for a trip logged before the next fill-up: chain from the last known reading. */
    fun estimate(lastOdometer: Double, gpsMiles: Double): Pair<Double, Double> =
        round1(lastOdometer) to round1(lastOdometer + gpsMiles)

    private fun round1(v: Double) = round(v * 10) / 10
}
