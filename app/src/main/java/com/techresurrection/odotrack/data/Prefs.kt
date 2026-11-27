package com.techresurrection.odotrack.data

import android.content.Context
import com.techresurrection.odotrack.core.LatLng
import com.techresurrection.odotrack.core.Rules
import java.time.LocalDate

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

    /** A weekday you're off work, so the 7:30-4 rule doesn't hide your own trips. */
    fun isDayOff(date: LocalDate): Boolean = p.getString("day_off", null) == date.toString()
    fun setDayOff(date: LocalDate, off: Boolean) =
        p.edit().putString("day_off", if (off) date.toString() else null).apply()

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
