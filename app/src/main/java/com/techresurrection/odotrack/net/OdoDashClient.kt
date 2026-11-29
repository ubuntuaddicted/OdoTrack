package com.techresurrection.odotrack.net

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ApiException(val status: Int, message: String) : IOException(message)

data class VehicleInfo(val id: Int, val name: String, val lastOdometer: Double?)

/** Tiny client for the OdoDash REST API (fork with trip times and GPS distance). */
class OdoDashClient(private val baseUrl: String, private val apiKey: String) {

    fun vehicles(): List<VehicleInfo> {
        val arr = request("GET", "/api/v1/vehicles").getJSONArray("vehicles")
        return (0 until arr.length()).map { i ->
            val v = arr.getJSONObject(i)
            val stats = v.optJSONObject("stats")
            // OdoDash reports last_odometer as 0 until a trip or fill-up exists,
            // so take the higher of it and the vehicle's starting odometer.
            val last = stats?.takeUnless { it.isNull("last_odometer") }?.optDouble("last_odometer")
                ?.takeIf { !it.isNaN() && it > 0 }
            val start = v.takeUnless { it.isNull("starting_odometer") }?.optDouble("starting_odometer")
                ?.takeIf { !it.isNaN() && it > 0 }
            VehicleInfo(v.getInt("id"), v.optString("name"), listOfNotNull(last, start).maxOrNull())
        }
    }

    fun createTrip(vehicleId: Int, body: JSONObject): Long =
        request("POST", "/api/v1/vehicles/$vehicleId/trips", body).getLong("id")

    fun updateTrip(tripId: Long, body: JSONObject) {
        request("PUT", "/api/v1/trips/$tripId", body)
    }

    fun deleteTrip(tripId: Long) {
        request("DELETE", "/api/v1/trips/$tripId")
    }

    fun createFuel(vehicleId: Int, body: JSONObject): Long =
        request("POST", "/api/v1/vehicles/$vehicleId/fuel", body).getLong("id")

    private fun request(method: String, path: String, body: JSONObject? = null): JSONObject {
        val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw ApiException(code, "HTTP $code: ${text.take(300)}")
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }
}
