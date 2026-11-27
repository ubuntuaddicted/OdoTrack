package com.techresurrection.odotrack.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.techresurrection.odotrack.core.Purpose
import com.techresurrection.odotrack.tracking.TripFinisher
import com.techresurrection.odotrack.ui.MainActivity
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object Notifications {
    const val RECORDING_ID = 1
    private const val CH_RECORDING = "recording"
    private const val CH_ASK = "ask"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RECORDING, "Recording trip", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(
            NotificationChannel(CH_ASK, "Business or personal?", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun recording(context: Context): Notification =
        Notification.Builder(context, CH_RECORDING)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Recording trip")
            .setContentText("OdoTrack is logging this drive.")
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .build()

    fun askPurpose(context: Context, tripId: Long, miles: Double, ended: LocalDateTime, askCar: Boolean = false) {
        val text = "%.1f mi, ended %s".format(miles, ended.format(DateTimeFormatter.ofPattern("h:mm a")))
        val b = Notification.Builder(context, CH_ASK)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(if (askCar) "Your car or a work vehicle?" else "Business or personal trip?")
            .setContentText(if (askCar) "$text. No car Bluetooth during work hours." else text)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
        if (askCar) b.addAction(action(context, tripId, Purpose.WORK_VEHICLE, "Work vehicle"))
        val n = b
            .addAction(action(context, tripId, Purpose.BUSINESS, "Business"))
            .addAction(action(context, tripId, Purpose.PERSONAL, "Personal"))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(1000 + tripId.toInt(), n)
    }

    fun cancel(context: Context, tripId: Long) =
        context.getSystemService(NotificationManager::class.java).cancel(1000 + tripId.toInt())

    private fun action(context: Context, tripId: Long, purpose: Purpose, label: String): Notification.Action {
        val intent = Intent(context, PurposeReceiver::class.java)
            .putExtra("trip_id", tripId).putExtra("purpose", purpose.name)
        val pi = PendingIntent.getBroadcast(
            context, (tripId * 10 + purpose.ordinal).toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null, label, pi).build()
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
}

class PurposeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("trip_id", -1)
        val purpose = intent.getStringExtra("purpose")?.let { Purpose.valueOf(it) } ?: return
        if (id > 0) TripFinisher.setPurpose(context, id, purpose)
    }
}
