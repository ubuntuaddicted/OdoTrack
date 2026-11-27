package com.techresurrection.odotrack.core

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/** What a finished trip was. WORK_VEHICLE trips are not logged: they weren't in your car. */
enum class Purpose(val api: String?) {
    COMMUTE("commute"),
    BUSINESS("business"),
    PERSONAL("personal"),
    WORK_VEHICLE(null),
    UNKNOWN(null),
    TOO_SHORT(null),
}

data class TripSummary(
    val start: LatLng,
    val end: LatLng,
    val startTime: LocalDateTime,
    val endTime: LocalDateTime,
    val miles: Double,
)

/** A calendar appointment whose location has been turned into coordinates. */
data class Appointment(
    val title: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val location: LatLng,
)

/** Where the last business trip of the day ended, so the drive home counts too. */
data class BusinessStop(val place: LatLng, val date: java.time.LocalDate, val title: String)

data class Rules(
    val home: LatLng?,
    val work: LatLng?,
    val placeRadiusMeters: Double = 300.0,
    val workStart: LocalTime = LocalTime.of(7, 30),
    val workEnd: LocalTime = LocalTime.of(16, 0),
    val appointmentRadiusMeters: Double = 400.0,
    val arriveEarlyMinutes: Long = 90,
    val minMiles: Double = 0.3,
)

data class Classification(val purpose: Purpose, val description: String? = null) {
    companion object {
        /** Marks an unknown trip where the question is whose car it was, not why. */
        const val ASK_CAR = "Work hours, car not identified"
    }
}

/**
 * Daniel's rules, in order:
 *  1. Under [Rules.minMiles]: noise, ignore.
 *  2. Phone was on another car's Bluetooth (and not the Corolla's): not your car, not logged.
 *  3. Home <-> work: commute (own car, not deductible).
 *  4. No car Bluetooth at all, weekday 7:30-16:00, not off work, not to or from home:
 *     probably a work vehicle, so ask whose car it was instead of guessing.
 *     On the Corolla's Bluetooth this rule is skipped, so half days just work.
 *  5. Ends near a calendar appointment's address around its time: business.
 *  6. Starts where a business trip ended earlier the same day and ends at home or work:
 *     the drive back, business.
 *  7. Anything else: ask.
 */
class TripClassifier(private val rules: Rules) {

    fun classify(
        trip: TripSummary,
        appointments: List<Appointment> = emptyList(),
        lastBusinessStop: BusinessStop? = null,
        dayOff: Boolean = false,
        car: CarSignal = CarSignal.NONE,
    ): Classification {
        if (trip.miles < rules.minMiles) return Classification(Purpose.TOO_SHORT)
        if (car == CarSignal.OTHER) return Classification(Purpose.WORK_VEHICLE)

        val r = rules.placeRadiusMeters
        val startsHome = trip.start.within(rules.home, r)
        val endsHome = trip.end.within(rules.home, r)
        val startsWork = trip.start.within(rules.work, r)
        val endsWork = trip.end.within(rules.work, r)

        if ((startsHome && endsWork) || (startsWork && endsHome)) {
            return Classification(Purpose.COMMUTE)
        }

        val maybeWorkVehicle = car == CarSignal.NONE && isWorkWindow(trip.startTime) &&
            !dayOff && !startsHome && !endsHome

        appointments
            .filter { trip.end.within(it.location, rules.appointmentRadiusMeters) }
            .firstOrNull {
                !trip.endTime.isBefore(it.start.minusMinutes(rules.arriveEarlyMinutes)) &&
                    !trip.endTime.isAfter(it.end)
            }
            ?.let { return Classification(Purpose.BUSINESS, it.title) }

        if (lastBusinessStop != null &&
            lastBusinessStop.date == trip.startTime.toLocalDate() &&
            trip.start.within(lastBusinessStop.place, rules.appointmentRadiusMeters) &&
            (endsHome || endsWork)
        ) {
            return Classification(Purpose.BUSINESS, "Return from ${lastBusinessStop.title}")
        }

        return Classification(Purpose.UNKNOWN, if (maybeWorkVehicle) Classification.ASK_CAR else null)
    }

    fun isWorkWindow(t: LocalDateTime): Boolean {
        if (t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY) return false
        val time = t.toLocalTime()
        return !time.isBefore(rules.workStart) && time.isBefore(rules.workEnd)
    }
}
