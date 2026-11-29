package com.techresurrection.odotrack.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.techresurrection.odotrack.core.Classification
import com.techresurrection.odotrack.core.Place
import com.techresurrection.odotrack.core.Places
import com.techresurrection.odotrack.core.Purpose
import com.techresurrection.odotrack.data.Prefs
import com.techresurrection.odotrack.data.Store
import com.techresurrection.odotrack.data.Trip
import com.techresurrection.odotrack.net.PlacesClient
import com.techresurrection.odotrack.tracking.TripFinisher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Where were you?": opened by tapping a "Business or personal?" notification, or from
 * "Needs an answer" in the app. Lists places you used near this spot before, then named
 * businesses within ~150 m on OpenStreetMap, closest first. Picking one saves the trip
 * as business with that name as its description.
 */
class PlacePickerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TRIP_ID = "trip_id"
        const val EXTRA_ASK_CAR = "ask_car"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tripId = intent.getLongExtra(EXTRA_TRIP_ID, -1)
        val trip = if (tripId > 0) Store(this).trip(tripId) else null
        if (trip == null) {
            toast("That trip was already removed.")
            finish()
            return
        }
        val askCar = intent.getBooleanExtra(EXTRA_ASK_CAR, false) || trip.description == Classification.ASK_CAR
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Picker(trip, askCar) }
            }
        }
    }

    @Composable
    private fun Picker(trip: Trip, askCar: Boolean) {
        val prefs = remember { Prefs(this) }
        val remembered = remember { prefs.rememberedPlaces() }
        var address by remember { mutableStateOf<String?>(null) }
        var addressDone by remember { mutableStateOf(false) }
        var nearby by remember { mutableStateOf<List<Place>>(emptyList()) }
        var status by remember { mutableStateOf("Looking up nearby businesses…") }
        var typed by remember { mutableStateOf("") }

        LaunchedEffect(trip.id) {
            address = withContext(Dispatchers.IO) { PlacesClient.address(this@PlacePickerActivity, trip.end) }
            addressDone = true
        }
        LaunchedEffect(trip.id) {
            status = try {
                nearby = withContext(Dispatchers.IO) { PlacesClient.nearby(trip.end) }
                if (nearby.isEmpty()) "No businesses on the map within 150 m. Type the name below." else ""
            } catch (e: Exception) {
                "Couldn't look up nearby businesses (no signal, or the map service is busy). Type the name below."
            }
        }

        val choices = Places.choices(trip.end, nearby, remembered)
        val fmt = SimpleDateFormat("EEE MMM d, h:mm a", Locale.US)

        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Where were you?", style = MaterialTheme.typography.headlineSmall)
            Text("Ended ${fmt.format(Date(trip.endMs))} · %.1f mi".format(trip.gpsMiles))
            Text(
                address ?: if (addressDone) "Address unknown" else "Finding the address…",
                style = MaterialTheme.typography.bodySmall,
            )
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)

            choices.forEach { c ->
                Button(onClick = { pick(trip, c.name) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(c.name)
                        val detail = listOfNotNull(
                            if (c.remembered) "used here before" else c.kind,
                            "%.0f m away".format(c.meters),
                        ).joinToString(" · ")
                        Text(detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            HorizontalDivider()
            OutlinedTextField(
                typed, { typed = it },
                label = { Text("Or type the business name") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { pick(trip, typed) }, enabled = typed.isNotBlank()) { Text("Save as business") }

            HorizontalDivider()
            OutlinedButton(onClick = { answer(trip, Purpose.PERSONAL) }, modifier = Modifier.fillMaxWidth()) {
                Text("Personal")
            }
            if (askCar) {
                OutlinedButton(onClick = { answer(trip, Purpose.WORK_VEHICLE) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Work vehicle, delete it")
                }
            }
            TextButton(onClick = { finish() }) { Text("Decide later") }
        }
    }

    private fun pick(trip: Trip, name: String) {
        TripFinisher.setBusinessPlace(this, trip.id, name)
        toast("Business: ${Places.cleanName(name)}")
        finish()
    }

    private fun answer(trip: Trip, purpose: Purpose) {
        TripFinisher.setPurpose(this, trip.id, purpose)
        finish()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
