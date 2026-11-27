package com.techresurrection.odotrack.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A point on the map. Plain Kotlin so the trip rules can be unit-tested off-device. */
data class LatLng(val lat: Double, val lng: Double)

const val METERS_PER_MILE = 1609.344

/** Great-circle distance in meters. */
fun distanceMeters(a: LatLng, b: LatLng): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLng = Math.toRadians(b.lng - a.lng)
    val h = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2) * sin(dLng / 2)
    return 2 * r * asin(sqrt(h))
}

fun LatLng.within(other: LatLng?, meters: Double): Boolean =
    other != null && distanceMeters(this, other) <= meters
