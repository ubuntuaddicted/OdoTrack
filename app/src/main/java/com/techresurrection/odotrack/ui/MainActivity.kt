package com.techresurrection.odotrack.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.bluetooth.BluetoothManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.techresurrection.odotrack.core.Classification
import com.techresurrection.odotrack.core.LatLng
import com.techresurrection.odotrack.core.Purpose
import com.techresurrection.odotrack.data.FuelEntry
import com.techresurrection.odotrack.data.Prefs
import com.techresurrection.odotrack.data.Store
import com.techresurrection.odotrack.net.OdoDashClient
import com.techresurrection.odotrack.notify.Notifications
import com.techresurrection.odotrack.sync.SyncWorker
import com.techresurrection.odotrack.tracking.CarBluetoothReceiver
import com.techresurrection.odotrack.tracking.TripFinisher
import com.techresurrection.odotrack.tracking.TripService
import com.techresurrection.odotrack.tracking.Transitions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val foregroundPerms = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACTIVITY_RECOGNITION,
        Manifest.permission.POST_NOTIFICATIONS,
        Manifest.permission.READ_CALENDAR,
        Manifest.permission.BLUETOOTH_CONNECT,
    )
    private var refresh by mutableIntStateOf(0)
    private val askForeground = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    private val askBackground = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notifications.createChannels(this)
        SyncWorker.schedulePeriodic(this)
        // Re-register on every open: an app update or Play services can drop the
        // registration, and registering twice is harmless.
        val prefs = Prefs(this)
        if (prefs.trackingEnabled && granted(Manifest.permission.ACTIVITY_RECOGNITION)) {
            try { Transitions.register(this) } catch (_: Exception) {}
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxWidth()) { Screen() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh++ // re-read trips and recording state whenever you come back to the app
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun allForeground() = foregroundPerms.all(::granted)
    private fun background() = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    @SuppressLint("MissingPermission")
    private fun withCurrentLocation(done: (LatLng) -> Unit) {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            toast("Location permission is needed first. Allow it, then tap again.")
            askForeground.launch(foregroundPerms)
            return
        }
        toast("Getting your location…")
        LocationServices.getFusedLocationProviderClient(this)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { l ->
                if (l == null) toast("Couldn't get a GPS fix. Make sure Location is on and try again.")
                else { done(LatLng(l.latitude, l.longitude)); toast("Saved") }
            }
            .addOnFailureListener { toast("Couldn't get your location: ${it.message}") }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    @Composable
    private fun Screen() {
        val prefs = remember { Prefs(this) }
        val store = remember { Store(this) }
        val scope = rememberCoroutineScope()
        val tick = refresh // bumps on resume and after permission answers, so everything below re-reads

        var url by remember { mutableStateOf(prefs.serverUrl) }
        var key by remember { mutableStateOf(prefs.apiKey) }
        var status by remember { mutableStateOf(if (prefs.isConfigured) "Connected: ${prefs.vehicleName}" else "Not connected yet") }
        var tracking by remember { mutableStateOf(prefs.trackingEnabled) }
        var offWork by remember(tick) { mutableStateOf(prefs.isOffWorkToday()) }
        var myCar by remember { mutableStateOf(prefs.myCarName) }
        var pickingCar by remember { mutableStateOf(false) }
        var otherCars by remember { mutableStateOf(prefs.otherCars()) }
        var pickingOther by remember { mutableStateOf(false) }
        // Deleting a trip asks twice: the first tap arms it, the second deletes.
        var confirmDelete by remember { mutableStateOf<Long?>(null) }
        var odo by remember { mutableStateOf("") }
        var gallons by remember { mutableStateOf("") }
        var cost by remember { mutableStateOf("") }
        var full by remember { mutableStateOf(true) }
        var fuelMsg by remember { mutableStateOf("") }
        var trips by remember(tick) { mutableStateOf(store.recentTrips(20)) }
        var places by remember { mutableStateOf(placesText(prefs)) }
        val recording = remember(tick) { TripService.running }

        val setupDone = prefs.isConfigured && prefs.home != null && prefs.work != null &&
            myCar != null && allForeground() && background() && tracking
        var showSetup by remember { mutableStateOf(!setupDone) }
        val fmt = SimpleDateFormat("EEE MMM d, h:mm a", Locale.US)
        fun reload() { trips = store.recentTrips(20) }

        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("OdoTrack", style = MaterialTheme.typography.headlineMedium)

            // What's happening right now, and the two things you touch day to day.
            Section(if (recording) "● Recording a trip" else "Not recording") {
                Text("Last driving signal: ${prefs.lastSignal ?: "none yet"}", style = MaterialTheme.typography.bodySmall)
                Text("Odometer estimate: %,.1f".format(prefs.lastOdometer), style = MaterialTheme.typography.bodySmall)
                if (!bluetoothOn()) {
                    Text("Bluetooth is off. Weekday trips 7:30-4 will ask whose car it was.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (!tracking) {
                    Text("Automatic recording is off (Setup, below).", color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(offWork, {
                        offWork = it
                        prefs.offWorkFromMs = if (it) System.currentTimeMillis() else 0L
                    })
                    Text("Off work for the rest of today")
                }
                if (recording) {
                    OutlinedButton(onClick = { TripService.stop(this@MainActivity); refreshSoon() }) { Text("Stop trip") }
                } else {
                    OutlinedButton(onClick = { TripService.start(this@MainActivity); refreshSoon() }) { Text("Start trip manually") }
                }
            }

            val unanswered = trips.filter { it.purpose == Purpose.UNKNOWN }
            if (unanswered.isNotEmpty()) {
                Section("Needs an answer") {
                    unanswered.forEach { t ->
                        Text("${fmt.format(Date(t.startMs))} · %.1f mi".format(t.gpsMiles))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { TripFinisher.setPurpose(this@MainActivity, t.id, Purpose.BUSINESS); reload() }) { Text("Business") }
                            OutlinedButton(onClick = { TripFinisher.setPurpose(this@MainActivity, t.id, Purpose.PERSONAL); reload() }) { Text("Personal") }
                        }
                        t.endPlace?.let { Text("Went to: $it", style = MaterialTheme.typography.bodySmall) }
                        OutlinedButton(onClick = { pickPlace(t.id) }) { Text("Where did I go?") }
                        if (t.description == Classification.ASK_CAR) {
                            OutlinedButton(onClick = { TripFinisher.setPurpose(this@MainActivity, t.id, Purpose.WORK_VEHICLE); reload() }) { Text("Work vehicle, delete it") }
                        } else {
                            OutlinedButton(onClick = { TripFinisher.notMyCar(this@MainActivity, t.id); reload() }) { Text("Not my car, delete it") }
                        }
                        HorizontalDivider()
                    }
                }
            }

            Section("Recent trips") {
                OutlinedButton(onClick = {
                    val n = store.pendingCount() + prefs.pendingServerDeletes().size
                    SyncWorker.enqueue(this@MainActivity)
                    reload()
                    toast(if (n == 0) "Nothing to send. Every answered trip is already in OdoDash."
                          else "Sending $n item(s). Needs WireGuard or home Wi-Fi; it retries until it gets through.")
                }) { Text("Sync now") }
                if (trips.isEmpty()) Text("No trips yet.")
                trips.filter { it.purpose != Purpose.UNKNOWN }.forEach { t ->
                    HorizontalDivider()
                    Text(fmt.format(Date(t.startMs)))
                    Text("%.1f mi · %s · %s".format(t.gpsMiles, t.purpose.name.lowercase(),
                        if (t.serverId != null && !t.dirty) "✓ in OdoDash" else "waiting to upload"),
                        style = MaterialTheme.typography.bodySmall)
                    t.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.endPlace?.let { "Went to: $it" } ?: "Place not recorded",
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { pickPlace(t.id) }) { Text(if (t.endPlace == null) "Add place" else "Change") }
                    }
                    // Fix a wrong answer: the change is re-sent to OdoDash at the next sync.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Change to:", style = MaterialTheme.typography.bodySmall)
                        listOf(Purpose.BUSINESS, Purpose.PERSONAL, Purpose.COMMUTE).filter { it != t.purpose }.forEach { p ->
                            TextButton(onClick = {
                                TripFinisher.setPurpose(this@MainActivity, t.id, p); reload()
                                toast("Changed to ${p.name.lowercase()}. OdoDash gets it at the next sync.")
                            }) { Text(p.name.lowercase().replaceFirstChar { it.uppercase() }) }
                        }
                    }
                    if (confirmDelete == t.id) {
                        Text("Delete this trip from the phone and OdoDash, and take its miles off your car's odometer?",
                            style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                TripFinisher.notMyCar(this@MainActivity, t.id); confirmDelete = null; reload()
                                toast("Deleted. It comes out of OdoDash at the next sync.")
                            }) { Text("Yes, delete it") }
                            OutlinedButton(onClick = { confirmDelete = null }) { Text("Keep it") }
                        }
                    } else {
                        TextButton(onClick = { confirmDelete = t.id }) { Text("Not my car, delete it") }
                    }
                }
            }

            Section("Odometer reading") {
                OutlinedTextField(odo, { odo = it }, label = { Text("Odometer") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(gallons, { gallons = it }, label = { Text("Gallons") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(cost, { cost = it }, label = { Text("Total $") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(full, { full = it }); Text("Filled the tank")
                }
                Button(onClick = {
                    val reading = odo.toDoubleOrNull()
                    if (reading == null) {
                        fuelMsg = "Enter the odometer reading."
                    } else {
                        val entry = FuelEntry(dateMs = System.currentTimeMillis(), odometer = reading,
                            gallons = gallons.toDoubleOrNull(), totalCost = cost.toDoubleOrNull(), fullTank = full)
                        scope.launch {
                            fuelMsg = withContext(Dispatchers.IO) { TripFinisher.recordFuel(this@MainActivity, entry) }
                            odo = ""; gallons = ""; cost = ""; reload()
                        }
                    }
                }) { Text("Save fill-up") }
                OutlinedButton(onClick = {
                    val reading = odo.toDoubleOrNull()
                    if (reading == null) {
                        fuelMsg = "Type the reading from the dash in Odometer first."
                    } else {
                        val was = prefs.lastOdometer
                        prefs.lastOdometer = reading
                        fuelMsg = "Odometer set to %,.1f (was %,.1f). No fill-up was recorded.".format(reading, was)
                        odo = ""; refresh++
                    }
                }) { Text("Correct odometer only (not a fill-up)") }
                if (fuelMsg.isNotEmpty()) Text(fuelMsg)
            }

            OutlinedButton(onClick = { showSetup = !showSetup }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showSetup) "Hide setup" else if (setupDone) "Setup ✓  (tap to change)" else "Setup: something still needs doing")
            }

            if (showSetup) {
                Section("Connect to OdoDash") {
                    OutlinedTextField(url, { url = it }, label = { Text("Server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(key, { key = it }, label = { Text("API key") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        prefs.serverUrl = url; prefs.apiKey = key
                        status = "Connecting..."
                        scope.launch {
                            status = withContext(Dispatchers.IO) {
                                try {
                                    val v = OdoDashClient(prefs.serverUrl, prefs.apiKey).vehicles().firstOrNull()
                                        ?: return@withContext "Connected, but no vehicles found."
                                    prefs.vehicleId = v.id; prefs.vehicleName = v.name
                                    if (prefs.lastOdometer <= 0.0) v.lastOdometer?.let { prefs.lastOdometer = it }
                                    "Connected: ${v.name} (OdoDash odometer ${v.lastOdometer ?: "?"})"
                                } catch (e: Exception) {
                                    "Couldn't connect: ${e.message}. Are you on home Wi-Fi or WireGuard?"
                                }
                            }
                        }
                    }) { Text("Save and connect") }
                    Text(status)
                }

                Section("Home and work") {
                    Text(places)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { withCurrentLocation { p -> prefs.home = p; places = placesText(prefs) } }) { Text("I'm at home") }
                        OutlinedButton(onClick = { withCurrentLocation { p -> prefs.work = p; places = placesText(prefs) } }) { Text("I'm at work") }
                    }
                }

                Section("My car's Bluetooth") {
                    Text(myCar?.let { "My car: $it" } ?: "Not chosen. Pick your car so work vehicles are never mixed in.")
                    Text("Trips on your car's Bluetooth are always yours, at any hour. Trips on another car's Bluetooth are skipped.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) askForeground.launch(foregroundPerms)
                        else pickingCar = !pickingCar
                    }) { Text(if (pickingCar) "Cancel" else "Choose my car") }
                    if (pickingCar) {
                        val devices = pairedDevices()
                        if (devices.isEmpty()) {
                            Text(if (bluetoothOn()) "No paired devices found." else "Turn Bluetooth on, then tap Choose my car again.",
                                color = MaterialTheme.colorScheme.error)
                        }
                        devices.forEach { (address, name, car) ->
                            Button(onClick = {
                                prefs.myCarAddress = address; prefs.myCarName = name
                                myCar = name; pickingCar = false
                            }, modifier = Modifier.fillMaxWidth()) { Text(if (car) "$name (car)" else name) }
                        }
                    }
                }

                Section("Other cars' Bluetooth") {
                    Text("Cars you drive that aren't yours, like a family member's. Trips on their Bluetooth are skipped. " +
                        "Add a car here if its trips still get logged: some car stereos don't identify as a car.",
                        style = MaterialTheme.typography.bodySmall)
                    if (otherCars.isEmpty()) Text("None added.")
                    otherCars.forEach { (address, name) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(name, modifier = Modifier.weight(1f))
                            TextButton(onClick = { prefs.removeOtherCar(address); otherCars = prefs.otherCars() }) { Text("Remove") }
                        }
                    }
                    OutlinedButton(onClick = {
                        if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) askForeground.launch(foregroundPerms)
                        else pickingOther = !pickingOther
                    }) { Text(if (pickingOther) "Cancel" else "Add another car") }
                    if (pickingOther) {
                        val devices = pairedDevices().filter {
                            !it.first.equals(prefs.myCarAddress, ignoreCase = true) && it.first !in otherCars
                        }
                        if (devices.isEmpty()) {
                            Text(if (bluetoothOn()) "No other paired devices found." else "Turn Bluetooth on, then tap Add another car again.",
                                color = MaterialTheme.colorScheme.error)
                        }
                        devices.forEach { (address, name, car) ->
                            Button(onClick = {
                                prefs.addOtherCar(address, name)
                                otherCars = prefs.otherCars(); pickingOther = false
                            }, modifier = Modifier.fillMaxWidth()) { Text(if (car) "$name (car)" else name) }
                        }
                    }
                }

                Section("Permissions and recording") {
                    if (!allForeground()) {
                        Text("Needs location, physical activity, notifications, calendar and nearby devices.")
                        Button(onClick = { askForeground.launch(foregroundPerms) }) { Text("Grant permissions") }
                    } else if (!background()) {
                        Text("Location must be set to \"Allow all the time\" so trips record with the screen off.")
                        Button(onClick = { askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) {
                            Text("Allow all the time")
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = tracking, onCheckedChange = { on ->
                                tracking = on; prefs.trackingEnabled = on
                                if (on) Transitions.register(this@MainActivity) else Transitions.unregister(this@MainActivity)
                            })
                            Text("  Record trips automatically")
                        }
                    }
                }
            }
        }
    }

    /** "Where did you go?" for one trip. Records the place only, never business/personal by itself. */
    private fun pickPlace(tripId: Long) = startActivity(
        Intent(this, PlacePickerActivity::class.java).putExtra(PlacePickerActivity.EXTRA_TRIP_ID, tripId))

    /** The service starts and stops a moment after the tap, so look again shortly after. */
    private fun refreshSoon() {
        window.decorView.postDelayed({ refresh++ }, 800)
        window.decorView.postDelayed({ refresh++ }, 3000)
    }

    @SuppressLint("MissingPermission")
    private fun bluetoothOn(): Boolean =
        getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    /** Paired Bluetooth devices as (address, name, looks like a car), cars first. */
    @SuppressLint("MissingPermission")
    private fun pairedDevices(): List<Triple<String, String, Boolean>> = try {
        getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            .map { Triple(it.address, it.name ?: it.address, CarBluetoothReceiver.isCar(it)) }
            .sortedWith(compareByDescending<Triple<String, String, Boolean>> { it.third }.thenBy { it.second })
    } catch (_: SecurityException) { emptyList() }

    private fun placesText(p: Prefs): String {
        fun s(l: LatLng?) = l?.let { "%.5f, %.5f".format(it.lat, it.lng) } ?: "not set"
        return "Home: ${s(p.home)}\nWork: ${s(p.work)}"
    }

    @Composable
    private fun Section(title: String, content: @Composable () -> Unit) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                content()
            }
        }
    }
}
