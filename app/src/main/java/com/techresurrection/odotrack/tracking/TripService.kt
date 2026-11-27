package com.techresurrection.odotrack.tracking

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.techresurrection.odotrack.core.DistanceAccumulator
import com.techresurrection.odotrack.core.LatLng
import com.techresurrection.odotrack.notify.Notifications

/**
 * Runs only while you're driving: started when Android reports you got into a
 * vehicle (or with the manual Start button), stopped when you get out.
 * Shows the required "recording trip" notification while it runs.
 */
class TripService : Service() {

    private val acc = DistanceAccumulator()
    private var startMs = 0L
    private var running = false
    private val client by lazy { LocationServices.getFusedLocationProviderClient(this) }

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            for (loc in result.locations) {
                acc.add(LatLng(loc.latitude, loc.longitude), loc.accuracy, loc.time)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission") // checked in MainActivity before tracking can be enabled
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> finishTrip()
            else -> if (!running) {
                running = true
                Companion.running = true
                startMs = System.currentTimeMillis()
                startForeground(
                    Notifications.RECORDING_ID,
                    Notifications.recording(this),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
                )
                val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L)
                    .setMinUpdateDistanceMeters(15f)
                    .build()
                client.requestLocationUpdates(req, callback, Looper.getMainLooper())
            }
        }
        return START_STICKY
    }

    private fun finishTrip() {
        Companion.running = false
        if (running) {
            running = false
            client.removeLocationUpdates(callback)
            val start = acc.first
            val end = acc.lastPoint
            if (start != null && end != null) {
                val miles = acc.miles
                val s = startMs
                val e = System.currentTimeMillis()
                // Geocoding calendar addresses can block, so finish off the main thread.
                Thread { TripFinisher.finish(applicationContext, s, e, start, end, miles) }.start()
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        Companion.running = false
        if (running) client.removeLocationUpdates(callback)
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.techresurrection.odotrack.START"
        const val ACTION_STOP = "com.techresurrection.odotrack.STOP"

        /** True while a trip is being recorded, for the app screen. */
        @Volatile var running = false

        fun start(context: Context) =
            context.startForegroundService(Intent(context, TripService::class.java).setAction(ACTION_START))

        fun stop(context: Context) =
            context.startService(Intent(context, TripService::class.java).setAction(ACTION_STOP))
    }
}
