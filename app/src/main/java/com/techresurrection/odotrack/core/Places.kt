package com.techresurrection.odotrack.core

/** A named place: a business from OpenStreetMap, or one you picked or typed before. */
data class Place(val name: String, val location: LatLng, val kind: String? = null)

/** One row in the "Where were you?" list. */
data class PlaceChoice(val name: String, val meters: Double, val remembered: Boolean, val kind: String? = null)

/**
 * Turning a parking spot into a short list of places to pick from.
 * Plain Kotlin, no Android, so it can be unit-tested off-device.
 */
object Places {
    /** How far from where you parked to look for businesses. */
    const val SEARCH_RADIUS_METERS = 150

    /** A place you used before counts as "here" within this distance of where you parked. */
    const val REMEMBER_RADIUS_METERS = 150.0

    /**
     * Tighter radius for filling in a place name on its own, without asking, so a
     * neighbour of a place you used before isn't named by mistake. You can still change it.
     */
    const val AUTO_PLACE_RADIUS_METERS = 75.0

    const val MAX_CHOICES = 15
    const val MAX_REMEMBERED = 200

    /**
     * Places you used before and are near [here] come first (closest first), then
     * nearby businesses that aren't already listed under the same name, closest first.
     */
    fun choices(here: LatLng, nearby: List<Place>, remembered: List<Place>): List<PlaceChoice> {
        val mine = remembered
            .map { PlaceChoice(it.name, distanceMeters(here, it.location), remembered = true, kind = it.kind) }
            .filter { it.meters <= REMEMBER_RADIUS_METERS }
            .sortedBy { it.meters }
            .distinctBy { key(it.name) }
        val taken = mine.map { key(it.name) }.toSet()
        val found = nearby
            .filter { it.name.isNotBlank() && key(it.name) !in taken }
            .map { PlaceChoice(it.name.trim(), distanceMeters(here, it.location), remembered = false, kind = it.kind) }
            .filter { it.meters <= SEARCH_RADIUS_METERS }
            .sortedBy { it.meters }
            .distinctBy { key(it.name) }
        return (mine + found).take(MAX_CHOICES)
    }

    /** The closest place you used before within [radius] meters of [here], if any. */
    fun bestRemembered(here: LatLng, remembered: List<Place>, radius: Double = REMEMBER_RADIUS_METERS): Place? =
        remembered
            .map { it to distanceMeters(here, it.location) }
            .filter { it.second <= radius }
            .minByOrNull { it.second }
            ?.first

    /**
     * Adds [place] to the remembered list. The same name near the same spot replaces the
     * old entry (so it moves to the newest end); the oldest entries drop off past [max].
     */
    fun remember(list: List<Place>, place: Place, max: Int = MAX_REMEMBERED): List<Place> {
        val clean = place.copy(name = cleanName(place.name))
        if (clean.name.isEmpty()) return list
        val rest = list.filterNot {
            key(it.name) == key(clean.name) && distanceMeters(it.location, clean.location) <= REMEMBER_RADIUS_METERS
        }
        return (rest + clean).takeLast(max)
    }

    /** One line, no control characters, a sane length. Used for typed names too. */
    fun cleanName(name: String): String =
        name.replace(Regex("[\\r\\n\\t|]+"), " ").replace(Regex(" {2,}"), " ").trim().take(120)

    /** Stored one place per line as "lat|lng|name". */
    fun encode(list: List<Place>): String =
        list.joinToString("\n") { "${it.location.lat}|${it.location.lng}|${cleanName(it.name)}" }

    fun decode(s: String?): List<Place> = s.orEmpty().lines().mapNotNull { line ->
        val parts = line.split("|", limit = 3)
        if (parts.size != 3) return@mapNotNull null
        val lat = parts[0].toDoubleOrNull() ?: return@mapNotNull null
        val lng = parts[1].toDoubleOrNull() ?: return@mapNotNull null
        parts[2].takeIf { it.isNotBlank() }?.let { Place(it, LatLng(lat, lng)) }
    }

    /** "1234 S Example St, Franklin, WI 53132, USA" -> without the country. */
    fun shortAddress(line: String?): String? =
        line?.trim()?.removeSuffix(", USA")?.removeSuffix(", United States")?.takeIf { it.isNotEmpty() }

    /**
     * What OdoDash gets as a trip's start or end location: the place name if you recorded
     * one, then the street address, with the coordinates kept in brackets for the record.
     */
    fun locationText(address: String?, at: LatLng, place: String? = null): String {
        val coords = "%.5f, %.5f".format(at.lat, at.lng)
        val words = listOfNotNull(place?.let(::cleanName)?.takeIf { it.isNotEmpty() },
            address?.takeIf { it.isNotBlank() }).joinToString(" — ")
        return if (words.isEmpty()) coords else "$words ($coords)"
    }

    private fun key(name: String) = cleanName(name).lowercase()
}
