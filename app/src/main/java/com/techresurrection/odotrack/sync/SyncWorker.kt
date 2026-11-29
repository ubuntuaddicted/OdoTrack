package com.techresurrection.odotrack.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.techresurrection.odotrack.core.Classification
import com.techresurrection.odotrack.core.Places
import com.techresurrection.odotrack.core.Purpose
import com.techresurrection.odotrack.data.Prefs
import com.techresurrection.odotrack.data.Store
import com.techresurrection.odotrack.data.Trip
import com.techresurrection.odotrack.net.ApiException
import com.techresurrection.odotrack.net.OdoDashClient
import com.techresurrection.odotrack.net.PlacesClient
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Sends trips and fill-ups to OdoDash. OdoDash is only reachable at home or over
 * WireGuard, so failures are normal: the work just retries later. Unanswered
 * "business or personal?" trips are saved as personal after a day, so nothing
 * is overstated.
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val prefs = Prefs(applicationContext)
        if (!prefs.isConfigured) return Result.success()
        val store = Store(applicationContext)
        val api = OdoDashClient(prefs.serverUrl, prefs.apiKey)

        val dayAgo = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        // "Whose car?" trips wait for you: guessing personal could log a work vehicle's miles.
        store.unknownTrips().filter { it.endMs < dayAgo && it.description != Classification.ASK_CAR }.forEach {
            store.updateTrip(it.copy(purpose = Purpose.PERSONAL, dirty = true))
        }

        return try {
            // Trips removed as "not my car" after they were uploaded. Already gone (404) counts as done.
            for (id in prefs.pendingServerDeletes()) {
                try {
                    api.deleteTrip(id)
                } catch (e: ApiException) {
                    if (e.status != 404) throw e
                }
                prefs.removePendingServerDelete(id)
            }
            for (f in store.fuelToSync()) {
                val body = JSONObject()
                    .put("date", date(f.dateMs))
                    .put("odometer", f.odometer)
                    .put("is_full_tank", f.fullTank)
                f.gallons?.let { body.put("volume", it) }
                f.totalCost?.let { body.put("total_cost", it) }
                store.markFuelSynced(f.id, api.createFuel(prefs.vehicleId, body))
            }
            for (t in store.tripsToSync()) {
                val body = tripJson(t)
                if (t.serverId == null) {
                    val id = api.createTrip(prefs.vehicleId, body)
                    store.updateTrip(t.copy(serverId = id, dirty = false))
                } else {
                    api.updateTrip(t.serverId, body)
                    store.updateTrip(t.copy(dirty = false))
                }
            }
            Result.success()
        } catch (e: ApiException) {
            // 4xx means the request itself is wrong (bad key, bad data): retrying won't help.
            if (e.status in 400..499) Result.failure() else Result.retry()
        } catch (e: IOException) {
            Result.retry() // not on Wi-Fi/VPN, or the server is down
        }
    }

    private fun tripJson(t: Trip) = JSONObject()
        .put("date", date(t.startMs))
        .put("start_time", time(t.startMs))
        .put("end_time", time(t.endMs))
        .put("start_odometer", t.startOdometer)
        .put("end_odometer", t.endOdometer)
        .put("gps_distance", Math.round(t.gpsMiles * 10) / 10.0)
        .put("purpose", t.purpose.api)
        .put("description", t.description ?: JSONObject.NULL)
        // Place name (if recorded) and street address (from the phone's geocoder), with the
        // coordinates kept in brackets, so OdoDash shows where you went. Falls back to plain
        // coordinates if the lookup fails.
        .put("start_location", Places.locationText(PlacesClient.address(applicationContext, t.start), t.start, t.startPlace))
        .put("end_location", Places.locationText(PlacesClient.address(applicationContext, t.end), t.end, t.endPlace))
        .put("notes", "Logged by OdoTrack")

    private fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    private fun time(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        .toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun enqueue(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("sync", ExistingWorkPolicy.REPLACE, req)
        }

        /** Catch-all every few hours, e.g. after you get home and back on Wi-Fi. */
        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(3, TimeUnit.HOURS).setConstraints(online).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("sync-periodic", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
