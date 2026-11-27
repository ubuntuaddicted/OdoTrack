package com.techresurrection.odotrack.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class TripClassifierTest {
    private val home = LatLng(42.8965053, -87.9890633)
    private val work = LatLng(43.0347225, -87.903214)
    private val connie = LatLng(43.1142289, -87.9160998)
    private val costco = LatLng(42.94584, -88.1056443)
    private val clf = TripClassifier(Rules(home = home, work = work))

    private fun t(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi)
    private fun trip(a: LatLng, b: LatLng, start: LocalDateTime, mins: Long = 30, miles: Double = 15.0) =
        TripSummary(a, b, start, start.plusMinutes(mins), miles)

    // Jan 31 2026 (Saturday): "Connie comp job" 10:00-11:00 at her address.
    private val connieJob = Appointment(
        "Connie comp job", t(2026, 1, 31, 10, 0), t(2026, 1, 31, 11, 0), connie)

    @Test fun `home to work is commute`() {
        assertEquals(Purpose.COMMUTE, clf.classify(trip(home, work, t(2026, 2, 11, 6, 50))).purpose)
    }

    @Test fun `leaving work early is still commute, not work vehicle`() {
        // Weekday 13:37 inside the work window, but it ends at home: your own car.
        assertEquals(Purpose.COMMUTE, clf.classify(trip(work, home, t(2026, 2, 6, 13, 37))).purpose)
    }

    @Test fun `weekday daytime run with no car bluetooth asks whose car it was`() {
        val r = clf.classify(trip(work, LatLng(42.948, -88.049), t(2026, 2, 12, 9, 15)))
        assertEquals(Purpose.UNKNOWN, r.purpose)
        assertEquals(Classification.ASK_CAR, r.description)
    }

    @Test fun `another car's bluetooth means not my car at any hour`() {
        val r = clf.classify(trip(work, LatLng(42.948, -88.049), t(2026, 2, 14, 19, 0)), car = CarSignal.OTHER)
        assertEquals(Purpose.WORK_VEHICLE, r.purpose)
    }

    @Test fun `corolla bluetooth during work hours is my car, a half day`() {
        val r = clf.classify(trip(work, costco, t(2026, 2, 12, 12, 5)), car = CarSignal.MINE)
        assertEquals(Purpose.UNKNOWN, r.purpose)
        assertEquals(null, r.description)
    }

    @Test fun `corolla bluetooth to a client appointment in work hours is business`() {
        val job = Appointment("Client", t(2026, 2, 12, 13, 0), t(2026, 2, 12, 14, 0), connie)
        val r = clf.classify(trip(work, connie, t(2026, 2, 12, 12, 20)), listOf(job), car = CarSignal.MINE)
        assertEquals(Purpose.BUSINESS, r.purpose)
    }

    @Test fun `day off turns the work window off`() {
        val r = clf.classify(trip(LatLng(42.763, -88.211), costco, t(2026, 1, 21, 12, 30)), dayOff = true)
        assertEquals(Purpose.UNKNOWN, r.purpose)
        assertEquals(null, r.description)
    }

    @Test fun `trip to a calendar appointment is business with its title`() {
        val r = clf.classify(trip(home, connie, t(2026, 1, 31, 9, 37)), listOf(connieJob))
        assertEquals(Purpose.BUSINESS, r.purpose)
        assertEquals("Connie comp job", r.description)
    }

    @Test fun `arriving after the appointment ended is not matched`() {
        val r = clf.classify(trip(home, connie, t(2026, 1, 31, 11, 30)), listOf(connieJob))
        assertEquals(Purpose.UNKNOWN, r.purpose)
    }

    @Test fun `drive home from the appointment is business`() {
        val stop = BusinessStop(connie, LocalDate.of(2026, 1, 31), "Connie comp job")
        val r = clf.classify(trip(connie, home, t(2026, 1, 31, 11, 22)), lastBusinessStop = stop)
        assertEquals(Purpose.BUSINESS, r.purpose)
        assertEquals("Return from Connie comp job", r.description)
    }

    @Test fun `going to Costco after the appointment is not business`() {
        // Jan 3: Connie, then Costco, then home. Only home<->Connie is business.
        val stop = BusinessStop(connie, LocalDate.of(2026, 1, 3), "Connie comp job")
        val r = clf.classify(trip(connie, costco, t(2026, 1, 3, 10, 23)), lastBusinessStop = stop)
        assertEquals(Purpose.UNKNOWN, r.purpose)
    }

    @Test fun `return leg the next day does not count`() {
        val stop = BusinessStop(connie, LocalDate.of(2026, 1, 30), "Connie comp job")
        val r = clf.classify(trip(connie, home, t(2026, 1, 31, 8, 0)), lastBusinessStop = stop)
        assertEquals(Purpose.UNKNOWN, r.purpose)
    }

    @Test fun `weekend trips are never the work vehicle`() {
        val r = clf.classify(trip(LatLng(43.0, -87.92), costco, t(2026, 1, 24, 10, 58)))
        assertEquals(Purpose.UNKNOWN, r.purpose)
    }

    @Test fun `tiny trips are ignored`() {
        val r = clf.classify(trip(home, LatLng(42.897, -87.989), t(2026, 1, 24, 12, 0), miles = 0.1))
        assertEquals(Purpose.TOO_SHORT, r.purpose)
    }

    @Test fun `work window edges`() {
        assertEquals(false, clf.isWorkWindow(t(2026, 2, 12, 7, 29)))
        assertEquals(true, clf.isWorkWindow(t(2026, 2, 12, 7, 30)))
        assertEquals(true, clf.isWorkWindow(t(2026, 2, 12, 15, 59)))
        assertEquals(false, clf.isWorkWindow(t(2026, 2, 12, 16, 0)))
    }
}
