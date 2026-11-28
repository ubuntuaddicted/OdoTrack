package com.techresurrection.odotrack.net

import android.content.Context
import android.location.Geocoder
import com.techresurrection.odotrack.core.LatLng
import com.techresurrection.odotrack.core.Place
import com.techresurrection.odotrack.core.Places
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Finds named businesses near a spot, from OpenStreetMap's public Overpass API.
 * Only the coordinates of where you parked are sent: no account, no key, nothing about you.
 */
object PlacesClient {
    private const val ENDPOINT = "https://overpass-api.de/api/interpreter"
    private const val USER_AGENT = "OdoTrack (https://github.com/ubuntuaddicted/OdoTrack)"

    /** The OSM tags that mark a business or a place you'd drive to for work. */
    private val KINDS = listOf("shop", "amenity", "office", "craft", "healthcare", "tourism", "leisure")

    /** Named things that are never where you were going. */
    private val SKIP_AMENITIES = setOf(
        "parking", "parking_space", "parking_entrance", "bicycle_parking", "motorcycle_parking",
        "bench", "waste_basket", "waste_disposal", "recycling", "toilets", "drinking_water",
        "vending_machine", "atm", "charging_station", "post_box", "telephone", "shelter",
    )

    /** Throws [IOException] when offline or when Overpass is busy; callers show a fallback. */
    fun nearby(at: LatLng, radiusMeters: Int = Places.SEARCH_RADIUS_METERS): List<Place> {
        val around = "around:$radiusMeters,${at.lat},${at.lng}"
        val query = buildString {
            append("[out:json][timeout:10];(")
            KINDS.forEach { append("nwr($around)[\"name\"][\"$it\"];") }
            append(");out center 60;")
        }
        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        val text = try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 8_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("Overpass HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
        return parse(text)
    }

    private fun parse(text: String): List<Place> {
        val elements = JSONObject(text).optJSONArray("elements") ?: return emptyList()
        return (0 until elements.length()).mapNotNull { i ->
            val e = elements.getJSONObject(i)
            val tags = e.optJSONObject("tags") ?: return@mapNotNull null
            val name = tags.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (tags.optString("amenity") in SKIP_AMENITIES) return@mapNotNull null
            // Nodes carry lat/lon; ways and relations carry a "center" from "out center".
            val point = if (e.has("lat")) e else e.optJSONObject("center") ?: return@mapNotNull null
            // e.g. shop=hardware -> "hardware"; office=yes -> "office".
            val kind = KINDS.firstNotNullOfOrNull { k ->
                tags.optString(k).takeIf { it.isNotBlank() }?.let { v -> if (v == "yes") k else v }
            }
            Place(name, LatLng(point.getDouble("lat"), point.getDouble("lon")), kind?.replace('_', ' '))
        }
    }

    /** Street address for a spot, via Android's built-in geocoder. Null if offline or unknown. */
    @Suppress("DEPRECATION")
    fun address(context: Context, at: LatLng): String? = try {
        Places.shortAddress(Geocoder(context).getFromLocation(at.lat, at.lng, 1)?.firstOrNull()?.getAddressLine(0))
    } catch (e: Exception) {
        null
    }
}
