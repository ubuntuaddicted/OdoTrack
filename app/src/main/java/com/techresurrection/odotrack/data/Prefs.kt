package com.techresurrection.odotrack.data

import android.content.Context
import com.techresurrection.odotrack.core.LatLng
import com.techresurrection.odotrack.core.Place
import com.techresurrection.odotrack.core.Places
import com.techresurrection.odotrack.core.Rules
import com.techresurrection.odotrack.core.CarEvent
import java.time.Instant
import java.time.ZoneId

/**
 * Settings. Kept in the app's private storage, which only this app can read.
 * The API key never leaves the phone except in requests to your own OdoDash.
 */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("odotrack", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = p.getString("server_url", "https://ododash.techresurrection.com")!!
        set(v) = p.edit().putString("server_url", v.trim().trimEnd('/')).apply()

    var apiKey: String
        get() = p.getString("api_key", "")!!
        set(v) = p.edit().putString("api_key", v.trim()).apply()

    var vehicleId: Int
        get() = p.getInt("vehicle_id", 0)
        set(v) = p.edit().putInt("vehicle_id", v).apply()

    var vehicleName: String
        get() = p.getString("vehicle_name", "")!!
        set(v) = p.edit().putString("vehicle_name", v).apply()

    var home: LatLng?
        get() = latLng("home")
        set(v) = putLatLng("home", v)

    var work: LatLng?
        get() = latLng("work")
        set(v) = putLatLng("work", v)

    var trackingEnabled: Boolean
        get() = p.getBoolean("tracking", false)
        set(v) = p.edit().putBoolean("tracking", v).apply()

    /** The last real or estimated odometer the app knows, used to chain new trips. */
    var lastOdometer: Double
        get() = p.getString("last_odo_s", null)?.toDoubleOrNull() ?: 0.0
        set(v) = p.edit().putString("last_odo_s", v.toString()).apply()

    /**
     * When you said you were off work for the rest of the day (a day off or a half day).
     * Any trip ending after this, the same day, is treated as off work.
     */
    var offWorkFromMs: Long
        get() = p.getLong("off_from", 0L)
        set(v) = p.edit().putLong("off_from", v).apply()

    fun isOffWork(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val from = offWorkFromMs
        if (from <= 0 || atMs < from) return false
        return Instant.ofEpochMilli(from).atZone(zone).toLocalDate() == Instant.ofEpochMilli(atMs).atZone(zone).toLocalDate()
    }

    fun isOffWorkToday(): Boolean = isOffWork(System.currentTimeMillis())

    /** Your own car's Bluetooth (the Corolla), picked from the phone's paired devices. */
    var myCarAddress: String?
        get() = p.getString("my_car_addr", null)
        set(v) = p.edit().putString("my_car_addr", v).apply()

    var myCarName: String?
        get() = p.getString("my_car_name", null)
        set(v) = p.edit().putString("my_car_name", v).apply()

    /**
     * Other cars you drive (e.g. a family member's), as address to name. Trips on
     * their Bluetooth are skipped, even if the car stereo doesn't report itself as a car.
     */
    fun otherCars(): Map<String, String> = (p.getString("other_cars", "") ?: "").lines()
        .mapNotNull { line -> line.split("|", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }
        .toMap()

    @Synchronized
    fun addOtherCar(address: String, name: String) = saveOtherCars(otherCars() + (address to name))

    @Synchronized
    fun removeOtherCar(address: String) = saveOtherCars(otherCars() - address)

    private fun saveOtherCars(cars: Map<String, String>) =
        p.edit().putString("other_cars", cars.entries.joinToString("\n") { "${it.key}|${it.value}" }).apply()

    /** OdoDash trip ids still to delete (trips removed as "not my car" after they were uploaded). */
    fun pendingServerDeletes(): Set<Long> =
        (p.getString("pending_deletes", "") ?: "").split(",").mapNotNull { it.toLongOrNull() }.toSet()

    @Synchronized
    fun addPendingServerDelete(id: Long) = savePendingDeletes(pendingServerDeletes() + id)

    @Synchronized
    fun removePendingServerDelete(id: Long) = savePendingDeletes(pendingServerDeletes() - id)

    private fun savePendingDeletes(ids: Set<Long>) =
        p.edit().putString("pending_deletes", ids.joinToString(",")).apply()

    /** Recent car Bluetooth connects/disconnects, newest last, capped at [MAX_EVENTS]. */
    fun carEvents(): List<CarEvent> = (p.getString("car_events", "") ?: "").lines().mapNotNull { line ->
        val parts = line.split("|")
        if (parts.size != 3) null
        else CarEvent(parts[0], parts[1] == "1", parts[2].toLongOrNull() ?: return@mapNotNull null)
    }

    @Synchronized
    fun addCarEvent(e: CarEvent) {
        val all = (carEvents() + e).takeLast(MAX_EVENTS)
        p.edit().putString("car_events", all.joinToString("\n") {
            "${it.address}|${if (it.connected) 1 else 0}|${it.atMs}"
        }).apply()
    }

    companion object { const val MAX_EVENTS = 40 }

    /** The last vehicle enter/exit Android reported, e.g. "Got in, Fri 4:13 PM". */
    var lastSignal: String?
        get() = p.getString("last_signal", null)
        set(v) = p.edit().putString("last_signal", v).apply()

    /** Business places you picked or typed before, so they're offered first next time. */
    fun rememberedPlaces(): List<Place> = Places.decode(p.getString("known_places", null))

    @Synchronized
    fun rememberPlace(place: Place) {
        p.edit().putString("known_places", Places.encode(Places.remember(rememberedPlaces(), place))).apply()
    }

    fun rules() = Rules(home = home, work = work)

    val isConfigured: Boolean get() = apiKey.isNotBlank() && vehicleId > 0

    private fun latLng(key: String): LatLng? {
        val s = p.getString(key, null) ?: return null
        val parts = s.split(",")
        return if (parts.size == 2) LatLng(parts[0].toDouble(), parts[1].toDouble()) else null
    }

    private fun putLatLng(key: String, v: LatLng?) =
        p.edit().putString(key, v?.let { "${it.lat},${it.lng}" }).apply()
}
