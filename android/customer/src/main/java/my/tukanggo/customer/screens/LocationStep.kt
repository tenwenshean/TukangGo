package my.tukanggo.customer.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.ui.Banner
import my.tukanggo.core.ui.MapPin
import my.tukanggo.core.ui.PinKind
import my.tukanggo.core.ui.PrimaryButton
import my.tukanggo.core.ui.SectionCard
import my.tukanggo.core.ui.TukangMap
import my.tukanggo.core.util.DEFAULT_CENTER
import my.tukanggo.core.util.LOCATION_PERMISSIONS
import my.tukanggo.core.util.Locations

/**
 * Where the customer wants the worker to come. Set once on the Home tab (step 1),
 * then every booking uses it. Remembered on this phone per account.
 */
object BookingPlace {
    var pin by mutableStateOf<LatLng?>(null)
    var area by mutableStateOf("")
    var address by mutableStateOf("")
    var confirmed by mutableStateOf(false)
    private var loadedFor: String? = null

    private fun prefs(ctx: Context, uid: String) = ctx.getSharedPreferences("booking_place_$uid", Context.MODE_PRIVATE)

    /** Restores the last confirmed place for the signed-in account (once per account). */
    fun load(ctx: Context) {
        val uid = Api.uid() ?: return
        if (loadedFor == uid) return
        loadedFor = uid
        val p = prefs(ctx, uid)
        val lat = p.getString("lat", null)?.toDoubleOrNull()
        val lng = p.getString("lng", null)?.toDoubleOrNull()
        val addr = p.getString("address", "").orEmpty()
        if (lat != null && lng != null && addr.isNotBlank()) {
            pin = LatLng(lat, lng)
            area = p.getString("area", "").orEmpty()
            address = addr
            confirmed = true
        } else {
            pin = null; area = ""; address = ""; confirmed = false
        }
    }

    fun confirm(ctx: Context) {
        val at = pin ?: return
        confirmed = true
        val uid = Api.uid() ?: return
        prefs(ctx, uid).edit()
            .putString("lat", at.latitude.toString())
            .putString("lng", at.longitude.toString())
            .putString("area", area)
            .putString("address", address.trim())
            .apply()
    }
}

/** Numbered step title used on the Home tab: (1) Where…, (2) What… */
@Composable
fun StepHeader(number: Int, title: String, done: Boolean = false, active: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val bg = when {
            done -> MaterialTheme.colorScheme.primary
            active -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.surfaceVariant
        }
        val fg = if (done || active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
        Box(Modifier.size(26.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.Filled.Check, null, tint = fg, modifier = Modifier.size(16.dp))
            else Text("$number", color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Text(
            title, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            color = if (active || done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Step 1: pick the service location. Shows the map with a movable pin, the address field and
 * "Confirm location". Once confirmed it collapses to a one-line summary with "Change".
 */
@Composable
fun LocationStep(modifier: Modifier = Modifier, onConfirmed: () -> Unit = {}) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { BookingPlace.load(ctx) }

    AnimatedContent(targetState = BookingPlace.confirmed, label = "location-step", modifier = modifier) { confirmed ->
        if (confirmed) LocationSummary(onChange = { BookingPlace.confirmed = false })
        else LocationEditor(onConfirmed = { BookingPlace.confirm(ctx); onConfirmed() })
    }
}

@Composable
private fun LocationSummary(onChange: () -> Unit) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.LocationOn, null, tint = MaterialTheme.colorScheme.primary) }
            Column(Modifier.weight(1f)) {
                Text("Workers will come to", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(BookingPlace.area.ifBlank { "Your pinned location" }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(BookingPlace.address, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onChange) { Text("Change") }
        }
    }
}

@Composable
private fun LocationEditor(onConfirmed: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var locating by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }

    suspend fun useCurrentLocation() {
        locating = true
        val here = Locations.current(ctx)
        if (here != null) {
            BookingPlace.pin = here
            hint = null
        } else {
            if (BookingPlace.pin == null) BookingPlace.pin = DEFAULT_CENTER
            hint = if (!Locations.hasPermission(ctx))
                "Location access is off. Tap the map to drop the pin on your place, or allow location and tap \"Use my current location\"."
            else
                "We couldn't read your GPS. Tap the map to drop the pin on your place."
        }
        locating = false
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        scope.launch { useCurrentLocation() }
    }

    // First time: wait briefly for the app's startup permission prompt, then centre on the user.
    LaunchedEffect(Unit) {
        if (BookingPlace.pin != null) return@LaunchedEffect
        locating = true
        for (i in 0 until 15) {
            if (Locations.hasPermission(ctx)) break
            delay(1000)
        }
        useCurrentLocation()
    }
    // Look up the area name and a suggested street address whenever the pin moves.
    LaunchedEffect(BookingPlace.pin) {
        val p = BookingPlace.pin ?: return@LaunchedEffect
        val (area, full) = Locations.describe(ctx, p)
        BookingPlace.area = area
        if (full.isNotBlank()) BookingPlace.address = full
    }

    SectionCard {
        Text(
            "Drop the pin on your place so nearby workers can find you.",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val p = BookingPlace.pin
        if (p == null) {
            Box(
                Modifier.fillMaxWidth().height(220.dp).clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Finding your location…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            TukangMap(
                pins = listOf(MapPin("job", p, "Job location", PinKind.Job)),
                modifier = Modifier.fillMaxWidth().height(220.dp),
                onMapClick = { BookingPlace.pin = it },
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Tap the map to move the pin.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = !locating,
                    onClick = {
                        if (Locations.hasPermission(ctx)) scope.launch { useCurrentLocation() }
                        else permission.launch(LOCATION_PERMISSIONS)
                    },
                ) {
                    Icon(Icons.Filled.MyLocation, null, modifier = Modifier.size(16.dp))
                    Text(if (locating) "  Locating…" else "  Use my current location", fontSize = 13.sp)
                }
            }
        }
        hint?.let { Banner(it) }
        if (BookingPlace.area.isNotBlank()) {
            Text("📍 ${BookingPlace.area}", fontWeight = FontWeight.SemiBold)
        }
        OutlinedTextField(
            BookingPlace.address, { BookingPlace.address = it }, Modifier.fillMaxWidth(),
            label = { Text("Full address (unit / house no., street)") }, minLines = 2,
        )
        Text(
            "Workers only see the area until one accepts your job. Then they see the full address.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PrimaryButton(
            text = "Confirm location",
            enabled = p != null && BookingPlace.address.isNotBlank(),
            onClick = onConfirmed,
        )
    }
}
