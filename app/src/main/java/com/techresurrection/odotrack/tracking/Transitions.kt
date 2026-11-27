package com.techresurrection.odotrack.tracking

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import com.techresurrection.odotrack.data.Prefs

/**
 * Android's activity recognition tells us when you get into and out of a vehicle.
 * That starts and stops [TripService], so GPS only runs while driving.
 */
object Transitions {
    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, TransitionReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    @SuppressLint("MissingPermission") // ACTIVITY_RECOGNITION is requested before enabling
    fun register(context: Context) {
        val transitions = listOf(
            ActivityTransition.ACTIVITY_TRANSITION_ENTER,
            ActivityTransition.ACTIVITY_TRANSITION_EXIT,
        ).map {
            ActivityTransition.Builder()
                .setActivityType(DetectedActivity.IN_VEHICLE)
                .setActivityTransition(it)
                .build()
        }
        ActivityRecognition.getClient(context)
            .requestActivityTransitionUpdates(ActivityTransitionRequest(transitions), pendingIntent(context))
    }

    @SuppressLint("MissingPermission")
    fun unregister(context: Context) {
        ActivityRecognition.getClient(context).removeActivityTransitionUpdates(pendingIntent(context))
    }
}

class TransitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Prefs(context).trackingEnabled || !ActivityTransitionResult.hasResult(intent)) return
        val result = ActivityTransitionResult.extractResult(intent) ?: return
        val last = result.transitionEvents.lastOrNull { it.activityType == DetectedActivity.IN_VEHICLE } ?: return
        val what = if (last.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER) "Got in a vehicle" else "Got out"
        Prefs(context).lastSignal = "$what, " +
            java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.US).format(java.util.Date())
        try {
            when (last.transitionType) {
                ActivityTransition.ACTIVITY_TRANSITION_ENTER -> TripService.start(context)
                ActivityTransition.ACTIVITY_TRANSITION_EXIT -> TripService.stop(context)
            }
        } catch (e: IllegalStateException) {
            // "Left the vehicle" with no trip running: Android won't let a background
            // app start a plain service, and there's nothing to stop anyway.
        }
    }
}

/** Activity transition registrations don't survive a reboot or app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Prefs(context).trackingEnabled) Transitions.register(context)
    }
}
