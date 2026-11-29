package com.techresurrection.odotrack.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacesTest {
    // A parking spot, and points roughly 30 m / 90 m / 400 m north of it (1e-5 deg lat ~ 1.11 m).
    private val here = LatLng(42.9000, -88.0000)
    private fun north(m: Double) = LatLng(here.lat + m / 111_195.0, here.lng)

    @Test fun `nearby businesses are listed closest first and far ones dropped`() {
        val nearby = listOf(
            Place("Starbucks", north(90.0), "cafe"),
            Place("Menards", north(30.0), "doityourself"),
            Place("Far Away Shop", north(400.0), "shop"),
        )
        val c = Places.choices(here, nearby, remembered = emptyList())
        assertEquals(listOf("Menards", "Starbucks"), c.map { it.name })
        assertEquals(30.0, c[0].meters, 1.0)
        assertTrue(c.none { it.remembered })
    }

    @Test fun `places used here before come first and are not repeated from the map`() {
        val nearby = listOf(Place("Menards", north(20.0)), Place("Connie's office", north(60.0)))
        val remembered = listOf(Place("connie's office", north(5.0)), Place("Other town client", north(5_000.0)))
        val c = Places.choices(here, nearby, remembered)
        assertEquals(listOf("connie's office", "Menards"), c.map { it.name })
        assertTrue(c[0].remembered)
    }

    @Test fun `duplicate names on the map show once`() {
        val nearby = listOf(Place("Kwik Trip", north(40.0)), Place("Kwik Trip", north(60.0)), Place("  ", north(1.0)))
        assertEquals(listOf("Kwik Trip"), Places.choices(here, nearby, emptyList()).map { it.name })
    }

    @Test fun `best remembered is the closest within range, or none`() {
        val list = listOf(Place("A", north(100.0)), Place("B", north(10.0)), Place("C", north(2_000.0)))
        assertEquals("B", Places.bestRemembered(here, list)?.name)
        assertNull(Places.bestRemembered(here, listOf(Place("C", north(2_000.0)))))
    }

    @Test fun `auto-filled names use the tighter radius`() {
        val list = listOf(Place("Next door", north(100.0)))
        assertEquals("Next door", Places.bestRemembered(here, list)?.name)
        assertNull(Places.bestRemembered(here, list, Places.AUTO_PLACE_RADIUS_METERS))
    }

    @Test fun `remembering the same place again replaces it and moves it to the end`() {
        val start = listOf(Place("Menards", north(0.0)), Place("Costco", north(5_000.0)))
        val after = Places.remember(start, Place("menards", north(10.0)))
        assertEquals(listOf("Costco", "menards"), after.map { it.name })
    }

    @Test fun `the remembered list is capped, oldest dropped`() {
        var list = emptyList<Place>()
        repeat(5) { i -> list = Places.remember(list, Place("P$i", north(i * 1_000.0)), max = 3) }
        assertEquals(listOf("P2", "P3", "P4"), list.map { it.name })
    }

    @Test fun `typed names are cleaned and blank ones ignored`() {
        assertEquals("Joe's Shop", Places.cleanName("  Joe's |\n Shop  "))
        assertEquals(emptyList<Place>(), Places.remember(emptyList(), Place("   ", here)))
    }

    @Test fun `encode and decode round trip, bad lines skipped`() {
        val list = listOf(Place("Menards", LatLng(42.1, -88.2)), Place("A, B & C LLC", LatLng(43.0, -87.9)))
        val text = Places.encode(list) + "\ngarbage\n1|2|"
        assertEquals(list, Places.decode(text))
        assertEquals(emptyList<Place>(), Places.decode(null))
    }

    @Test fun `addresses drop the country and keep coordinates for the record`() {
        assertEquals("1 Main St, Franklin, WI 53132", Places.shortAddress("1 Main St, Franklin, WI 53132, USA"))
        assertNull(Places.shortAddress("  "))
        assertEquals("1 Main St (42.90000, -88.00000)", Places.locationText("1 Main St", here))
        assertEquals("42.90000, -88.00000", Places.locationText(null, here))
    }

    @Test fun `a recorded place name leads the location text`() {
        assertEquals("Menards — 1 Main St (42.90000, -88.00000)", Places.locationText("1 Main St", here, "Menards"))
        assertEquals("Menards (42.90000, -88.00000)", Places.locationText(null, here, "Menards"))
        assertEquals("1 Main St (42.90000, -88.00000)", Places.locationText("1 Main St", here, "  "))
    }
}
