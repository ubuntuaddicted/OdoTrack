package com.techresurrection.odotrack.core

/** Which car the phone was paired with during a drive. */
enum class CarSignal { MINE, OTHER, NONE }

/** A car Bluetooth connect or disconnect, as recorded by the Bluetooth receiver. */
data class CarEvent(val address: String, val connected: Boolean, val atMs: Long)

/**
 * Works out which car a trip was driven in from the car Bluetooth connections
 * around it. Your car wins if it was connected at any point during the trip,
 * so a quick hop from a work vehicle into the Corolla still counts as yours.
 */
object CarDetector {
    /** A connection that ended this long before the trip started still counts. */
    const val LEAD_MS = 2 * 60_000L

    /**
     * Whether a Bluetooth connection goes in the car log: your car, a car you added
     * under "Other cars", or anything that reports itself as a car stereo or hands-free
     * kit. The "Other cars" list exists because some car stereos report a different
     * device type, and those connections would otherwise be ignored.
     */
    fun shouldRecord(address: String, myCar: String?, otherCars: Collection<String>, reportsAsCar: Boolean): Boolean =
        address.equals(myCar, ignoreCase = true) ||
            otherCars.any { it.equals(address, ignoreCase = true) } ||
            reportsAsCar

    fun detect(events: List<CarEvent>, myCar: String?, startMs: Long, endMs: Long): CarSignal {
        // Until you pick your car, a connection proves nothing about whose car it is.
        if (myCar.isNullOrBlank()) return CarSignal.NONE
        val from = startMs - LEAD_MS
        val open = mutableMapOf<String, Long>()
        val overlapped = mutableSetOf<String>()
        for (e in events.sortedBy { it.atMs }) {
            if (e.atMs > endMs) break
            if (e.connected) {
                open[e.address] = e.atMs
            } else {
                val since = open.remove(e.address) ?: Long.MIN_VALUE
                if (e.atMs >= from && since <= endMs) overlapped += e.address
            }
        }
        overlapped += open.keys // still connected when the trip ended
        return when {
            overlapped.any { it.equals(myCar, ignoreCase = true) } -> CarSignal.MINE
            overlapped.isNotEmpty() -> CarSignal.OTHER
            else -> CarSignal.NONE
        }
    }
}
