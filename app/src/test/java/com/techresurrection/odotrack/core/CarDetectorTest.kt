package com.techresurrection.odotrack.core

import org.junit.Assert.assertEquals
import org.junit.Test

class CarDetectorTest {
    private val corolla = "AA:BB:CC:DD:EE:01"
    private val van = "AA:BB:CC:DD:EE:02"
    private val min = 60_000L
    private val start = 1_000 * min
    private val end = start + 30 * min

    private fun on(a: String, m: Long) = CarEvent(a, true, m)
    private fun off(a: String, m: Long) = CarEvent(a, false, m)

    @Test fun `no events is none`() =
        assertEquals(CarSignal.NONE, CarDetector.detect(emptyList(), corolla, start, end))

    @Test fun `corolla connected a minute after the trip starts is mine`() =
        assertEquals(CarSignal.MINE, CarDetector.detect(
            listOf(on(corolla, start + min), off(corolla, end + min)), corolla, start, end))

    @Test fun `corolla connected long before and still connected is mine`() =
        assertEquals(CarSignal.MINE, CarDetector.detect(listOf(on(corolla, start - 60 * min)), corolla, start, end))

    @Test fun `work van during the trip is other`() =
        assertEquals(CarSignal.OTHER, CarDetector.detect(
            listOf(on(van, start), off(van, end)), corolla, start, end))

    @Test fun `van that disconnected well before the trip does not count`() =
        assertEquals(CarSignal.NONE, CarDetector.detect(
            listOf(on(van, start - 120 * min), off(van, start - 10 * min)), corolla, start, end))

    @Test fun `connection after the trip ended does not count`() =
        assertEquals(CarSignal.NONE, CarDetector.detect(listOf(on(van, end + 5 * min)), corolla, start, end))

    @Test fun `van then corolla in the same window is mine`() =
        assertEquals(CarSignal.MINE, CarDetector.detect(
            listOf(on(van, start - 30 * min), off(van, start - min), on(corolla, start + min)), corolla, start, end))

    @Test fun `no car chosen yet is none, so nothing gets thrown away`() =
        assertEquals(CarSignal.NONE, CarDetector.detect(listOf(on(corolla, start)), null, start, end))

    private val momsCar = "AA:BB:CC:DD:EE:03"
    private val headphones = "AA:BB:CC:DD:EE:04"

    @Test fun `my car is recorded even if it does not report as a car`() =
        assertEquals(true, CarDetector.shouldRecord(corolla, corolla, emptyList(), reportsAsCar = false))

    @Test fun `a car on the other cars list is recorded whatever type it reports`() =
        assertEquals(true, CarDetector.shouldRecord(momsCar, corolla, listOf("aa:bb:cc:dd:ee:03"), reportsAsCar = false))

    @Test fun `an unknown device that reports as a car is recorded`() =
        assertEquals(true, CarDetector.shouldRecord(van, corolla, emptyList(), reportsAsCar = true))

    @Test fun `headphones are not recorded`() =
        assertEquals(false, CarDetector.shouldRecord(headphones, corolla, listOf(momsCar), reportsAsCar = false))

    @Test fun `trip in a car from the other cars list is other`() =
        assertEquals(CarSignal.OTHER, CarDetector.detect(
            listOf(on(momsCar, start), off(momsCar, end)), corolla, start, end))
}
