package com.techresurrection.odotrack.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.techresurrection.odotrack.core.LatLng
import com.techresurrection.odotrack.core.Purpose

/** A trip recorded on the phone. Kept until OdoDash has it, then kept as history. */
data class Trip(
    val id: Long = 0,
    val startMs: Long,
    val endMs: Long,
    val start: LatLng,
    val end: LatLng,
    val gpsMiles: Double,
    val purpose: Purpose,
    val description: String?,
    val startOdometer: Double,
    val endOdometer: Double,
    val serverId: Long? = null,
    /** True when odometer, purpose or place changed after it was sent; the sync PATCHes it. */
    val dirty: Boolean = true,
    /** Where you set off from / went, e.g. "Menards", if known. Only a name: never the purpose. */
    val startPlace: String? = null,
    val endPlace: String? = null,
)

data class FuelEntry(
    val id: Long = 0,
    val dateMs: Long,
    val odometer: Double,
    val gallons: Double?,
    val totalCost: Double?,
    val fullTank: Boolean,
    val serverId: Long? = null,
)

/** Plain SQLite: no annotation processors, so the build stays simple. */
class Store(context: Context) : SQLiteOpenHelper(context, "odotrack.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE trips(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL,
                start_lat REAL, start_lng REAL, end_lat REAL, end_lng REAL,
                gps_miles REAL NOT NULL, purpose TEXT NOT NULL, description TEXT,
                start_odo REAL NOT NULL, end_odo REAL NOT NULL,
                server_id INTEGER, dirty INTEGER NOT NULL DEFAULT 1,
                start_place TEXT, end_place TEXT)"""
        )
        db.execSQL(
            """CREATE TABLE fuel(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date_ms INTEGER NOT NULL, odometer REAL NOT NULL,
                gallons REAL, total_cost REAL, full_tank INTEGER NOT NULL,
                server_id INTEGER)"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v2: place names for where a trip started and ended. Existing trips keep everything.
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE trips ADD COLUMN start_place TEXT")
            db.execSQL("ALTER TABLE trips ADD COLUMN end_place TEXT")
        }
    }

    fun insertTrip(t: Trip): Long = writableDatabase.insert("trips", null, t.values())

    fun updateTrip(t: Trip) {
        writableDatabase.update("trips", t.values(), "id=?", arrayOf(t.id.toString()))
    }

    fun deleteTrip(id: Long) {
        writableDatabase.delete("trips", "id=?", arrayOf(id.toString()))
    }

    fun pendingCount(): Int = tripsToSync().size + fuelToSync().size

    fun trip(id: Long): Trip? = query("SELECT * FROM trips WHERE id=?", id.toString()).firstOrNull()

    fun recentTrips(limit: Int = 50): List<Trip> =
        query("SELECT * FROM trips ORDER BY start_ms DESC LIMIT $limit")

    fun unknownTrips(): List<Trip> =
        query("SELECT * FROM trips WHERE purpose=? ORDER BY start_ms", Purpose.UNKNOWN.name)

    /** Trips that still need sending or patching. Unknown ones wait for an answer. */
    fun tripsToSync(): List<Trip> =
        query("SELECT * FROM trips WHERE dirty=1 AND purpose IN (?,?,?) ORDER BY start_ms",
            Purpose.BUSINESS.name, Purpose.PERSONAL.name, Purpose.COMMUTE.name)

    /** Own-car trips driven after [sinceMs], oldest first, for odometer reconciliation. */
    fun ownCarTripsSince(sinceMs: Long): List<Trip> =
        query("SELECT * FROM trips WHERE start_ms>=? AND purpose IN (?,?,?,?) ORDER BY start_ms",
            sinceMs.toString(), Purpose.BUSINESS.name, Purpose.PERSONAL.name,
            Purpose.COMMUTE.name, Purpose.UNKNOWN.name)

    fun insertFuel(f: FuelEntry): Long = writableDatabase.insert("fuel", null, ContentValues().apply {
        put("date_ms", f.dateMs); put("odometer", f.odometer); put("gallons", f.gallons)
        put("total_cost", f.totalCost); put("full_tank", if (f.fullTank) 1 else 0)
        put("server_id", f.serverId)
    })

    fun fuelToSync(): List<FuelEntry> = readableDatabase.rawQuery(
        "SELECT * FROM fuel WHERE server_id IS NULL ORDER BY date_ms", null).use { c ->
        generateSequence { if (c.moveToNext()) c.toFuel() else null }.toList()
    }

    /** The fill-up before the newest one, i.e. the previous real odometer reading. */
    fun previousFuel(beforeMs: Long): FuelEntry? = readableDatabase.rawQuery(
        "SELECT * FROM fuel WHERE date_ms<? ORDER BY date_ms DESC LIMIT 1",
        arrayOf(beforeMs.toString())).use { c -> if (c.moveToNext()) c.toFuel() else null }

    /** The first fill-up after [afterMs], i.e. the next real odometer reading. */
    fun nextFuel(afterMs: Long): FuelEntry? = readableDatabase.rawQuery(
        "SELECT * FROM fuel WHERE date_ms>? ORDER BY date_ms ASC LIMIT 1",
        arrayOf(afterMs.toString())).use { c -> if (c.moveToNext()) c.toFuel() else null }

    fun markFuelSynced(id: Long, serverId: Long) {
        writableDatabase.update("fuel", ContentValues().apply { put("server_id", serverId) },
            "id=?", arrayOf(id.toString()))
    }

    private fun query(sql: String, vararg args: String): List<Trip> =
        readableDatabase.rawQuery(sql, arrayOf(*args)).use { c ->
            generateSequence { if (c.moveToNext()) c.toTrip() else null }.toList()
        }

    private fun Trip.values() = ContentValues().apply {
        put("start_ms", startMs); put("end_ms", endMs)
        put("start_lat", start.lat); put("start_lng", start.lng)
        put("end_lat", end.lat); put("end_lng", end.lng)
        put("gps_miles", gpsMiles); put("purpose", purpose.name); put("description", description)
        put("start_odo", startOdometer); put("end_odo", endOdometer)
        put("server_id", serverId); put("dirty", if (dirty) 1 else 0)
        put("start_place", startPlace); put("end_place", endPlace)
    }

    private fun Cursor.d(col: String) = getDouble(getColumnIndexOrThrow(col))
    private fun Cursor.l(col: String) = getLong(getColumnIndexOrThrow(col))
    private fun Cursor.s(col: String): String? = getColumnIndexOrThrow(col).let { if (isNull(it)) null else getString(it) }
    private fun Cursor.nl(col: String): Long? = getColumnIndexOrThrow(col).let { if (isNull(it)) null else getLong(it) }

    private fun Cursor.toTrip() = Trip(
        id = l("id"), startMs = l("start_ms"), endMs = l("end_ms"),
        start = LatLng(d("start_lat"), d("start_lng")), end = LatLng(d("end_lat"), d("end_lng")),
        gpsMiles = d("gps_miles"), purpose = Purpose.valueOf(s("purpose")!!),
        description = s("description"), startOdometer = d("start_odo"), endOdometer = d("end_odo"),
        serverId = nl("server_id"), dirty = l("dirty") == 1L,
        startPlace = s("start_place"), endPlace = s("end_place"),
    )

    private fun Cursor.toFuel() = FuelEntry(
        id = l("id"), dateMs = l("date_ms"), odometer = d("odometer"),
        gallons = getColumnIndexOrThrow("gallons").let { if (isNull(it)) null else getDouble(it) },
        totalCost = getColumnIndexOrThrow("total_cost").let { if (isNull(it)) null else getDouble(it) },
        fullTank = l("full_tank") == 1L, serverId = nl("server_id"),
    )
}
