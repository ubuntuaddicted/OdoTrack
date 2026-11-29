package com.techresurrection.odotrack.tracking

import android.content.Context
import com.techresurrection.odotrack.core.BusinessStop
import com.techresurrection.odotrack.core.CarDetector
import com.techresurrection.odotrack.core.Classification
import com.techresurrection.odotrack.core.LatLng
import com.techresurrection.odotrack.core.OdometerReconciler
import com.techresurrection.odotrack.core.OdoTrip
import com.techresurrection.odotrack.core.Place
import com.techresurrection.odotrack.core.Places
import com.techresurrection.odotrack.core.Purpose
import com.techresurrection.odotrack.core.TripClassifier
import com.techresurrection.odotrack.core.TripRemoval
import com.techresurrection.odotrack.core.TripSummary
import com.techresurrection.odotrack.data.FuelEntry
import com.techresurrection.odotrack.data.Prefs
import com.techresurrection.odotrack.data.Store
import com.techresurrection.odotrack.data.Trip
import com.techresurrection.odotrack.notify.Notifications
import com.techresurrection.odotrack.sync.SyncWorker
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Everything that happens when a drive ends, and when a fill-up is entered. */
object TripFinisher {

    fun finish(context: Context, startMs: Long, endMs: Long, start: LatLng, end: LatLng, gpsMiles: Double) {
        val prefs = Prefs(context)
        val store = Store(context)
        val summary = TripSummary(start, end, local(startMs), local(endMs), gpsMiles)
        val today = summary.startTime.toLocalDate()

        val result = TripClassifier(prefs.rules()).classify(
            summary,
            appointments = CalendarMatcher(context).appointmentsAround(endMs),
            lastBusinessStop = lastBusinessStop(context),
            dayOff = prefs.isOffWork(endMs),
            car = CarDetector.detect(prefs.carEvents(), prefs.myCarAddress, startMs, endMs),
        )
        if (result.purpose == Purpose.TOO_SHORT || result.purpose == Purpose.WORK_VEHICLE) return

        val (so, eo) = OdometerReconciler.estimate(prefs.lastOdometer, gpsMiles)
        prefs.lastOdometer = eo
        // Name the start and end after places you recorded there before (location only).
        val known = prefs.rememberedPlaces()
        val startPlace = Places.bestRemembered(start, known, Places.AUTO_PLACE_RADIUS_METERS)?.name
        val endPlace = Places.bestRemembered(end, known, Places.AUTO_PLACE_RADIUS_METERS)?.name
        val id = store.insertTrip(
            Trip(startMs = startMs, endMs = endMs, start = start, end = end, gpsMiles = gpsMiles,
                purpose = result.purpose, description = result.description,
                startOdometer = so, endOdometer = eo, startPlace = startPlace, endPlace = endPlace)
        )

        if (result.purpose == Purpose.BUSINESS && result.description?.startsWith("Return from") != true) {
            saveBusinessStop(context, BusinessStop(end, today, result.description ?: "Business"))
        }
        if (result.purpose == Purpose.UNKNOWN) {
            Notifications.askPurpose(context, id, gpsMiles, local(endMs),
                askCar = result.description == Classification.ASK_CAR, place = endPlace)
        }
        SyncWorker.enqueue(context)
    }

    /** The answer from the notification or the app. */
    fun setPurpose(context: Context, tripId: Long, purpose: Purpose) {
        val store = Store(context)
        val trip = store.trip(tripId) ?: return
        if (purpose == Purpose.WORK_VEHICLE) return discard(context, trip)
        val description = trip.description.takeUnless { it == Classification.ASK_CAR }
        store.updateTrip(trip.copy(purpose = purpose, description = description, dirty = true))
        Notifications.cancel(context, tripId)
        SyncWorker.enqueue(context)
    }

    /**
     * Records where you went, from the "Where did you go?" picker. Only the place:
     * whether the trip was business or personal is a separate answer ([setPurpose]).
     * The name is remembered for this spot, so later trips ending here get it filled in.
     */
    fun setPlace(context: Context, tripId: Long, placeName: String) {
        val name = Places.cleanName(placeName)
        if (name.isEmpty()) return
        val store = Store(context)
        val trip = store.trip(tripId) ?: return
        store.updateTrip(trip.copy(endPlace = name, dirty = true))
        // Remember where you parked, not the shop's map pin: that's what the next trip ends near.
        Prefs(context).rememberPlace(Place(name, trip.end))
        SyncWorker.enqueue(context)
    }

    /**
     * "Not my car": a trip in someone else's car (or a work vehicle) that was logged
     * as yours. Works on any trip, answered or not, and also removes it from OdoDash.
     */
    fun notMyCar(context: Context, tripId: Long) {
        val trip = Store(context).trip(tripId) ?: return
        discard(context, trip)
    }

    /**
     * Drops a trip that wasn't in your car and takes its miles back off the odometer
     * chain (see [TripRemoval]). If it was already uploaded, it's queued for deletion
     * in OdoDash; the next sync sends that.
     */
    private fun discard(context: Context, trip: Trip) {
        val store = Store(context)
        val prefs = Prefs(context)
        val miles = trip.endOdometer - trip.startOdometer
        store.deleteTrip(trip.id)
        Notifications.cancel(context, trip.id)
        trip.serverId?.let { prefs.addPendingServerDelete(it) }
        if (miles > 0) {
            val later = store.ownCarTripsSince(trip.endMs)
            val plan = TripRemoval.plan(later.map { it.id to it.startMs }, store.nextFuel(trip.endMs)?.dateMs)
            val shift = plan.tripIds.toSet()
            later.filter { it.id in shift }.forEach { t ->
                store.updateTrip(t.copy(
                    startOdometer = t.startOdometer - miles,
                    endOdometer = t.endOdometer - miles, dirty = true))
            }
            if (plan.shiftRunningOdometer) prefs.lastOdometer = prefs.lastOdometer - miles
        }
        SyncWorker.enqueue(context)
    }

    /**
     * A fill-up is a real odometer reading. Record it, then line up every own-car trip
     * since the previous fill-up between the two readings, and resend changed trips.
     */
    fun recordFuel(context: Context, entry: FuelEntry): String {
        val store = Store(context)
        val prefs = Prefs(context)
        store.insertFuel(entry)
        prefs.lastOdometer = entry.odometer

        val previous = store.previousFuel(entry.dateMs)
            ?: return "Saved. This is your first fill-up, so it's the baseline for the next one."
        val trips = store.ownCarTripsSince(previous.dateMs).filter { it.startMs < entry.dateMs }
        val r = OdometerReconciler.reconcile(previous.odometer, entry.odometer, trips.map { OdoTrip(it.id, it.gpsMiles) })
        val byId = trips.associateBy { it.id }
        r.trips.forEach { o ->
            val t = byId.getValue(o.id)
            store.updateTrip(t.copy(startOdometer = o.startOdometer, endOdometer = o.endOdometer, dirty = true))
        }
        SyncWorker.enqueue(context)
        val real = entry.odometer - previous.odometer
        val gps = trips.sumOf { it.gpsMiles }
        return if (r.scaleRejected) {
            "Saved. Odometer moved %.1f mi but trips add up to %.1f mi, so some driving wasn't recorded. Trips were left at their GPS miles.".format(real, gps)
        } else {
            "Saved. %d trips adjusted to match the odometer (GPS was off by %+.1f%%).".format(trips.size, (r.scale - 1) * 100)
        }
    }

    private fun lastBusinessStop(context: Context): BusinessStop? {
        val p = context.getSharedPreferences("odotrack", Context.MODE_PRIVATE)
        val s = p.getString("biz_stop", null) ?: return null
        val parts = s.split("|", limit = 4)
        if (parts.size < 4) return null
        return BusinessStop(LatLng(parts[0].toDouble(), parts[1].toDouble()), LocalDate.parse(parts[2]), parts[3])
    }

    private fun saveBusinessStop(context: Context, stop: BusinessStop) {
        context.getSharedPreferences("odotrack", Context.MODE_PRIVATE).edit()
            .putString("biz_stop", "${stop.place.lat}|${stop.place.lng}|${stop.date}|${stop.title}").apply()
    }

    private fun local(ms: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())
}
