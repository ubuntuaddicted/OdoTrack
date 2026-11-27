package com.techresurrection.odotrack.ui

import android.Manifest
import android.annotation.SuppressLint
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
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxWidth()) { Screen() }
            }
        }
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
        @Suppress("UNUSED_VARIABLE") val tick = refresh // recompose after permission answers

        var url by remember { mutableStateOf(prefs.serverUrl) }
        var key by remember { mutableStateOf(prefs.apiKey) }
        var status by remember { mutableStateOf(if (prefs.isConfigured) "Vehicle: ${prefs.vehicleName}" else "Not connected yet") }
        var tracking by remember { mutableStateOf(prefs.trackingEnabled) }
        var offWork by remember { mutableStateOf(prefs.isOffWorkToday()) }
        var myCar by remember { mutableStateOf(prefs.myCarName) }
        var pickingCar by remember { mutableStateOf(false) }
        var odo by remember { mutableStateOf("") }
        var gallons by remember { mutableStateOf("") }
        var cost by remember { mutableStateOf("") }
        var full by remember { mutableStateOf(true) }
        var fuelMsg by remember { mutableStateOf("") }
        var trips by remember { mutableStateOf(store.recentTrips(20)) }
        var places by remember { mutableStateOf(placesText(prefs)) }

        Column(
            Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("OdoTrack", style = MaterialTheme.typography.headlineMedium)

            Section("1. Connect to OdoDash") {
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
                                "Vehicle: ${v.name} (odometer ${v.lastOdometer ?: "?"})"
                            } catch (e: Exception) {
                                "Couldn't connect: ${e.message}. Are you on home Wi-Fi or WireGuard?"
                            }
                        }
                    }
                }) { Text("Save and connect") }
                Text(status)
            }

            Section("2. Home and work") {
                Text(places)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { withCurrentLocation { p -> prefs.home = p; places = placesText(prefs) } }) {
                        Text("I'm at home")
                    }
                    OutlinedButton(onClick = { withCurrentLocation { p -> prefs.work = p; places = placesText(prefs) } }) {
                        Text("I'm at work")
                    }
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
                    pairedDevices().forEach { (address, name, car) ->
                        Button(onClick = {
                            prefs.myCarAddress = address; prefs.myCarName = name
                            myCar = name; pickingCar = false
                        }, modifier = Modifier.fillMaxWidth()) { Text(if (car) "$name (car)" else name) }
                    }
                }
            }

            Section("3. Permissions and tracking") {
                if (!allForeground()) {
                    Text("Needs location, physical activity, notifications and calendar.")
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(offWork, {
                        offWork = it
                        prefs.offWorkFromMs = if (it) System.currentTimeMillis() else 0L
                    })
                    Text("Off work for the rest of today (day off or half day)")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { TripService.start(this@MainActivity) }) { Text("Start trip") }
                    OutlinedButton(onClick = { TripService.stop(this@MainActivity); trips = store.recentTrips(20) }) { Text("Stop trip") }
                }
            }

            Section("Fill-up (real odometer)") {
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
                            odo = ""; gallons = ""; cost = ""; trips = store.recentTrips(20)
                        }
                    }
                }) { Text("Save fill-up") }
                if (fuelMsg.isNotEmpty()) Text(fuelMsg)
            }

            Section("Recent trips") {
                OutlinedButton(onClick = {
                    val n = store.pendingCount()
                    SyncWorker.enqueue(this@MainActivity)
                    trips = store.recentTrips(20)
                    toast(if (n == 0) "Nothing to send. Every answered trip is already in OdoDash."
                          else "Sending $n item(s). Needs WireGuard or home Wi-Fi; it retries until it gets through.")
                }) { Text("Sync now") }
                if (trips.isEmpty()) Text("No trips yet.")
                val fmt = SimpleDateFormat("EEE MMM d, h:mm a", Locale.US)
                trips.forEach { t ->
                    HorizontalDivider()
                    Text("${fmt.format(Date(t.startMs))}  ·  %.1f mi  ·  %s%s".format(
                        t.gpsMiles, t.purpose.name.lowercase(), if (t.serverId != null && !t.dirty) "  ✓" else ""))
                    t.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (t.purpose == Purpose.UNKNOWN) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { TripFinisher.setPurpose(this@MainActivity, t.id, Purpose.BUSINESS); trips = store.recentTrips(20) }) { Text("Business") }
                            OutlinedButton(onClick = { TripFinisher.setPurpose(this@MainActivity, t.id, Purpose.PERSONAL); trips = store.recentTrips(20) }) { Text("Personal") }
                        }
                        if (t.description == Classification.ASK_CAR) {
                            OutlinedButton(onClick = { TripFinisher.setPurpose(this@MainActivity, t.id, Purpose.WORK_VEHICLE); trips = store.recentTrips(20) }) { Text("Work vehicle, delete it") }
                        }
                    }
                }
            }
        }
    }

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
