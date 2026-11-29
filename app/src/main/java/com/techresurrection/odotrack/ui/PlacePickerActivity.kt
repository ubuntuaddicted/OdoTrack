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
 * "Where did you go?": opened by tapping a trip notification, or from the trip list.
 * Lists places you recorded near this spot before, then named businesses within ~150 m
 * on OpenStreetMap, closest first. The pick is saved as the trip's end place only;
 * business or personal stays a separate answer (asked here too if it's still open).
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
        var status by remember { mutableStateOf("Looking up nearby places…") }
        var selected by remember { mutableStateOf(trip.endPlace) }
        var typed by remember { mutableStateOf("") }
        val unanswered = trip.purpose == Purpose.UNKNOWN

        LaunchedEffect(trip.id) {
            address = withContext(Dispatchers.IO) { PlacesClient.address(this@PlacePickerActivity, trip.end) }
            addressDone = true
        }
        LaunchedEffect(trip.id) {
            status = try {
                nearby = withContext(Dispatchers.IO) { PlacesClient.nearby(trip.end) }
                if (nearby.isEmpty()) "No places on the map within 150 m. Type the name below." else ""
            } catch (e: Exception) {
                "Couldn't look up nearby places (no signal, or the map service is busy). Type the name below."
            }
        }

        val choices = Places.choices(trip.end, nearby, remembered)
        val fmt = SimpleDateFormat("EEE MMM d, h:mm a", Locale.US)
        val chosen = typed.takeIf { it.isNotBlank() } ?: selected

        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Where did you go?", style = MaterialTheme.typography.headlineSmall)
            Text("Ended ${fmt.format(Date(trip.endMs))} · %.1f mi".format(trip.gpsMiles))
            Text(
                address ?: if (addressDone) "Address unknown" else "Finding the address…",
                style = MaterialTheme.typography.bodySmall,
            )
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)

            choices.forEach { c ->
                val isPicked = typed.isBlank() && c.name.equals(selected, ignoreCase = true)
                val label: @Composable () -> Unit = {
                    Column(Modifier.fillMaxWidth()) {
                        Text(if (isPicked) "✓ ${c.name}" else c.name)
                        val detail = listOfNotNull(
                            if (c.remembered) "recorded here before" else c.kind,
                            "%.0f m away".format(c.meters),
                        ).joinToString(" · ")
                        Text(detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
                val onPick = { selected = c.name; typed = "" }
                if (isPicked) Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) { label() }
                else OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) { label() }
            }

            OutlinedTextField(
                typed, { typed = it },
                label = { Text("Or type the place name") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Text(
                chosen?.let { "Place: ${Places.cleanName(it)}" } ?: "No place picked yet (that's fine).",
                style = MaterialTheme.typography.bodySmall,
            )

            HorizontalDivider()
            if (unanswered) {
                // The place and the trip type are separate answers; save both at once here.
                Text("Was this trip business or personal?")
                Button(onClick = { save(trip, chosen, Purpose.BUSINESS) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Business")
                }
                Button(onClick = { save(trip, chosen, Purpose.PERSONAL) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Personal")
                }
                if (askCar) {
                    OutlinedButton(onClick = { save(trip, null, Purpose.WORK_VEHICLE) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Work vehicle, delete it")
                    }
                }
                if (chosen != null) {
                    OutlinedButton(onClick = { save(trip, chosen, null) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Save the place, answer business/personal later")
                    }
                }
            } else {
                Button(onClick = { save(trip, chosen, null) }, enabled = chosen != null, modifier = Modifier.fillMaxWidth()) {
                    Text("Save place")
                }
            }
            TextButton(onClick = { finish() }) { Text("Cancel") }
        }
    }

    /** Records the place (if any), then the trip type (if given). The type is never inferred from the place. */
    private fun save(trip: Trip, place: String?, purpose: Purpose?) {
        if (purpose != Purpose.WORK_VEHICLE && !place.isNullOrBlank()) {
            TripFinisher.setPlace(this, trip.id, place)
        }
        if (purpose != null) TripFinisher.setPurpose(this, trip.id, purpose)
        val msg = listOfNotNull(
            place?.takeIf { purpose != Purpose.WORK_VEHICLE && it.isNotBlank() }?.let { "Place: ${Places.cleanName(it)}" },
            purpose?.let { if (it == Purpose.WORK_VEHICLE) "Deleted (work vehicle)" else it.name.lowercase().replaceFirstChar(Char::uppercase) },
        ).joinToString(" · ")
        if (msg.isNotEmpty()) toast(msg)
        finish()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
