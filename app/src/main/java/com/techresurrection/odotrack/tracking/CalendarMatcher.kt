package com.techresurrection.odotrack.tracking

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.provider.CalendarContract
import com.techresurrection.odotrack.core.Appointment
import com.techresurrection.odotrack.core.LatLng
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Reads appointments around a trip's end from the phone's own calendar (your
 * Google Calendar syncs into it) and turns their addresses into coordinates.
 * Nothing leaves the phone except the event title, which becomes the trip's
 * description in OdoDash.
 */
class CalendarMatcher(private val context: Context) {

    fun appointmentsAround(endMs: Long): List<Appointment> {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val from = endMs - 6 * 3_600_000L
        val to = endMs + 3 * 3_600_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, from)
            android.content.ContentUris.appendId(it, to)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.ALL_DAY,
        )
        val out = mutableListOf<Appointment>()
        context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(4) == 1) continue // all-day events have no useful time window
                val place = c.getString(3)?.takeIf { it.isNotBlank() } ?: continue
                val where = geocode(place) ?: continue
                out += Appointment(
                    title = c.getString(0) ?: "Appointment",
                    start = local(c.getLong(1)),
                    end = local(c.getLong(2)),
                    location = where,
                )
            }
        }
        return out
    }

    @Suppress("DEPRECATION")
    private fun geocode(address: String): LatLng? = try {
        Geocoder(context).getFromLocationName(address, 1)?.firstOrNull()?.let { LatLng(it.latitude, it.longitude) }
    } catch (e: Exception) {
        null
    }

    private fun local(ms: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())
}
