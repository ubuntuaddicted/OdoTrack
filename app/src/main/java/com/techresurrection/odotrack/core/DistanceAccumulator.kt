package com.techresurrection.odotrack.core

/**
 * Adds up GPS distance for one trip while ignoring the noise a phone produces:
 * fixes with poor accuracy, tiny jitter while stopped, and jumps that would need
 * an impossible speed.
 */
class DistanceAccumulator(
    private val maxAccuracyMeters: Float = 50f,
    private val minStepMeters: Double = 10.0,
    private val maxSpeedMetersPerSec: Double = 72.0, // about 160 mph
) {
    private var last: LatLng? = null
    private var lastTimeMs: Long = 0
    var first: LatLng? = null
        private set
    var meters: Double = 0.0
        private set

    val miles: Double get() = meters / METERS_PER_MILE
    val lastPoint: LatLng? get() = last

    /** Returns true when the fix was used. */
    fun add(point: LatLng, accuracyMeters: Float, timeMs: Long): Boolean {
        if (accuracyMeters > maxAccuracyMeters) return false
        val prev = last
        if (prev == null) {
            first = point
            last = point
            lastTimeMs = timeMs
            return true
        }
        val step = distanceMeters(prev, point)
        if (step < minStepMeters) return false
        val seconds = (timeMs - lastTimeMs) / 1000.0
        if (seconds > 0 && step / seconds > maxSpeedMetersPerSec) return false
        meters += step
        last = point
        lastTimeMs = timeMs
        return true
    }
}
