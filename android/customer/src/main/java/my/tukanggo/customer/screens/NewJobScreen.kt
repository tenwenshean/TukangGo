package my.tukanggo.customer.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.Favourite
import my.tukanggo.core.data.JobType
import my.tukanggo.core.data.friendly
import my.tukanggo.core.ui.AskStartupPermissions
import my.tukanggo.core.ui.Banner
import my.tukanggo.core.ui.BannerKind
import my.tukanggo.core.ui.LoadingBox
import my.tukanggo.core.ui.MapPin
import my.tukanggo.core.ui.PinKind
import my.tukanggo.core.ui.PrimaryButton
import my.tukanggo.core.ui.ScreenScaffold
import my.tukanggo.core.ui.SectionCard
import my.tukanggo.core.ui.Tag
import my.tukanggo.core.ui.TukangMap
import my.tukanggo.core.util.DEFAULT_CENTER
import my.tukanggo.core.util.Locations
import my.tukanggo.core.util.firstName
import my.tukanggo.core.util.rm
import kotlin.math.roundToInt

/** Pick a job, set a price inside the fair range, drop the pin, book. */
@Composable
fun NewJobScreen(
    categoryId: String,
    preferredWorkerId: String?,
    onBack: () -> Unit,
    onBooked: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var types by remember { mutableStateOf<List<JobType>?>(null) }
    var selected by remember { mutableStateOf<JobType?>(null) }
    var price by remember { mutableFloatStateOf(0f) }
    var pin by remember { mutableStateOf<LatLng?>(null) }
    var area by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var favourite by remember { mutableStateOf<Favourite?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var locationAsked by remember { mutableStateOf(false) }

    AskStartupPermissions { locationAsked = true }

    LaunchedEffect(categoryId) {
        runCatching { Api.jobTypes(categoryId) }
            .onSuccess { list ->
                types = list
                list.firstOrNull()?.let { selected = it; price = midpoint(it) }
            }
            .onFailure { error = it.friendly(); types = emptyList() }
        if (preferredWorkerId != null) {
            favourite = runCatching { Api.myFavourites() }.getOrNull()?.firstOrNull { it.workerId == preferredWorkerId }
        }
    }
    LaunchedEffect(locationAsked) {
        if (!locationAsked || pin != null) return@LaunchedEffect
        pin = Locations.current(ctx) ?: DEFAULT_CENTER
    }
    LaunchedEffect(pin) {
        val p = pin ?: return@LaunchedEffect
        val (a, full) = Locations.describe(ctx, p)
        area = a
        if (full.isNotBlank()) address = full
    }

    ScreenScaffold(title = categoryName(categoryId), onBack = onBack) { pad ->
        val list = types
        if (list == null) {
            LoadingBox(Modifier.fillMaxSize().padding(pad))
            return@ScreenScaffold
        }
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            favourite?.let {
                Banner("${firstName(it.fullName)} gets this job first. If they don't accept within 15 seconds, other workers nearby can take it.", BannerKind.Success)
            }

            Text("Choose a job", fontWeight = FontWeight.SemiBold)
            list.forEach { t ->
                val on = t.id == selected?.id
                Card(
                    onClick = { selected = t; price = midpoint(t) },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    ),
                    border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, fontWeight = FontWeight.SemiBold)
                            if (t.requiresLicence != null) Tag("Licensed workers only")
                        }
                        Text("${rm(t.minPrice)}–${rm(t.maxPrice).removePrefix("RM ")}", fontWeight = FontWeight.Bold)
                    }
                }
            }

            selected?.let { t ->
                SectionCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Your offer", fontWeight = FontWeight.Bold)
                        Text(rm(price.toDouble()), fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    val steps = (((t.maxPrice - t.minPrice) / 5).roundToInt() - 1).coerceAtLeast(0)
                    Slider(
                        value = price,
                        onValueChange = { price = (it / 5f).roundToInt() * 5f },
                        valueRange = t.minPrice.toFloat()..t.maxPrice.toFloat(),
                        steps = steps,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(rm(t.minPrice), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Fair price range", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(rm(t.maxPrice), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(priceHint(t, price.toDouble()), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Text("Where?", fontWeight = FontWeight.SemiBold)
            val p = pin
            if (p == null) {
                LoadingBox(Modifier.fillMaxWidth().height(200.dp))
            } else {
                TukangMap(
                    pins = listOf(MapPin("job", p, "Job location", PinKind.Job)),
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    onMapClick = { pin = it },
                )
                Text("Tap the map to move the pin.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { scope.launch { Locations.current(ctx)?.let { pin = it } } }) { Text("Use my current location") }
            }
            OutlinedTextField(
                address, { address = it }, Modifier.fillMaxWidth(),
                label = { Text("Full address (unit, street)") }, minLines = 2,
            )
            if (area.isNotBlank()) {
                Banner("Workers only see \"$area\" until one accepts your job. Then they see the full address.")
            }
            OutlinedTextField(
                note, { note = it }, Modifier.fillMaxWidth(),
                label = { Text("Describe the problem (optional)") }, minLines = 2,
            )

            error?.let { Banner(it, BannerKind.Error) }
            PrimaryButton(
                text = "Book now · ${rm(price.toDouble())}",
                loading = busy,
                enabled = selected != null && pin != null && address.isNotBlank(),
                onClick = {
                    val t = selected ?: return@PrimaryButton
                    val at = pin ?: return@PrimaryButton
                    busy = true; error = null
                    scope.launch {
                        runCatching {
                            Api.requestJob(t.id, price.toDouble(), note, address, area, at.latitude, at.longitude, preferredWorkerId)
                        }.onSuccess { onBooked(it.id) }.onFailure { error = it.friendly() }
                        busy = false
                    }
                },
            )
            Text(
                "Payment: card/FPX checkout comes later. For this preview, booking is free.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun midpoint(t: JobType): Float = (((t.minPrice + t.maxPrice) / 2 / 5).roundToInt() * 5).toFloat()

private fun priceHint(t: JobType, price: Double): String {
    val mid = (t.minPrice + t.maxPrice) / 2
    return when {
        price < mid - 5 -> "Lower offers can take longer to get accepted."
        price > mid + 5 -> "Higher offers usually get accepted faster, by better-rated workers."
        else -> "Most jobs like this are accepted within a few minutes."
    }
}
