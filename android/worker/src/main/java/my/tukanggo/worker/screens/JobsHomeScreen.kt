package my.tukanggo.worker.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.Job
import my.tukanggo.core.data.Offer
import my.tukanggo.core.data.Profile
import my.tukanggo.core.data.Watch
import my.tukanggo.core.data.WorkerInfo
import my.tukanggo.core.data.friendly
import my.tukanggo.core.data.liveUpdates
import my.tukanggo.core.ui.Avatar
import my.tukanggo.core.ui.Banner
import my.tukanggo.core.ui.BannerKind
import my.tukanggo.core.ui.EmptyState
import my.tukanggo.core.ui.Gold
import my.tukanggo.core.ui.GoldSoft
import my.tukanggo.core.ui.Ok
import my.tukanggo.core.ui.OkSoft
import my.tukanggo.core.ui.PrimaryButton
import my.tukanggo.core.ui.RatingText
import my.tukanggo.core.ui.ScreenScaffold
import my.tukanggo.core.ui.SecondaryButton
import my.tukanggo.core.ui.SectionCard
import my.tukanggo.core.ui.Tag
import my.tukanggo.core.util.LOCATION_PERMISSIONS
import my.tukanggo.core.util.Locations
import my.tukanggo.core.util.Notifier
import my.tukanggo.core.util.rm
import my.tukanggo.worker.LocationService
import my.tukanggo.worker.MainActivity

@Composable
fun JobsHomeScreen(profile: Profile, bottomBar: @Composable () -> Unit, onOpenJob: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<WorkerInfo?>(null) }
    var online by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var offers by remember { mutableStateOf<List<Offer>>(emptyList()) }
    val deadlines = remember { mutableStateMapOf<Long, Long>() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyOffer by remember { mutableStateOf<Long?>(null) }

    suspend fun goOnline(on: Boolean) {
        runCatching { Api.setOnline(on) }
            .onSuccess {
                online = on
                if (on) {
                    runCatching { Locations.current(ctx)?.let { Api.updateMyLocation(it.latitude, it.longitude) } }
                    LocationService.start(ctx)
                } else if (activeJob == null) {
                    LocationService.stop(ctx)
                }
            }
            .onFailure { error = it.friendly() }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Locations.hasPermission(ctx)) scope.launch { goOnline(true) }
        else error = "Location permission is needed to receive jobs near you."
    }

    LaunchedEffect(Unit) {
        runCatching { Api.workerInfo(profile.id) }.onSuccess {
            info = it
            online = it.online
            if (online) LocationService.start(ctx)
        }
    }
    // Active job + offers. Offers refresh fast: they expire in 10 seconds (5 once others look too).
    suspend fun refresh() {
        runCatching {
            activeJob = Api.activeWorkerJob()
            if (activeJob != null) LocationService.start(ctx)
            val fresh = if (online && activeJob == null) Api.myOffers() else emptyList()
            val t = System.currentTimeMillis()
            fresh.forEach { o ->
                // A new offer, or a missed one coming back on the next round: notify once.
                val wasLive = (deadlines[o.offerId] ?: 0L) > t
                // The server owns the countdown (it may cut it to 5 s), so follow it on every refresh.
                deadlines[o.offerId] = t + o.secondsLeft * 1000L
                if (!wasLive && o.secondsLeft > 0) {
                    Notifier.show(
                        ctx, (o.offerId % Int.MAX_VALUE).toInt(),
                        (if (o.priority) "⭐ " else "") + "New job: ${o.jobName}",
                        "${rm(o.offerPrice)} · ${o.areaLabel} · %.1f km".format(o.distanceKm),
                        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            }
            offers = fresh
            error = null
        }.onFailure { error = it.friendly() }
    }
    LaunchedEffect(Unit) {
        liveUpdates(3_000, Watch("job_offers", "worker_id", profile.id), Watch("jobs", "worker_id", profile.id)).collect {
            refresh()
        }
    }
    // While an offer is on screen, poll every second so a cut to 5 s shows up quickly.
    val showingOffers = offers.isNotEmpty()
    LaunchedEffect(showingOffers) {
        while (showingOffers) {
            delay(1_000)
            refresh()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val visibleOffers = offers.filter { (deadlines[it.offerId] ?: 0L) > now }

    ScreenScaffold(title = "Jobs", bottomBar = bottomBar) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(profile.fullName)
                Column(Modifier.weight(1f)) {
                    Text(profile.fullName, fontWeight = FontWeight.Bold)
                    info?.let { RatingText(it.rating, it.ratingCount) }
                }
            }

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(if (online) Ok else Color(0xFF5D646D)).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(if (online) "You are online" else "You are offline", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(
                        if (online) "New jobs near you pop up here" else "Go online to receive jobs",
                        color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp,
                    )
                }
                Switch(
                    checked = online,
                    onCheckedChange = { on ->
                        if (on && !Locations.hasPermission(ctx)) permission.launch(LOCATION_PERMISSIONS)
                        else scope.launch { goOnline(on) }
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = Color.White.copy(alpha = 0.4f), checkedThumbColor = Color.White),
                )
            }

            error?.let { Banner(it, BannerKind.Error) }

            activeJob?.let { job ->
                SectionCard(Modifier.clickable { onOpenJob(job.id) }) {
                    Tag("Current job")
                    Text(job.jobName, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("${rm(job.offerPrice)} · ${job.areaLabel}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    PrimaryButton("Continue job", onClick = { onOpenJob(job.id) })
                }
                Banner("Free plan: new requests are paused until you finish this job.")
            }

            if (online && activeJob == null) {
                if (visibleOffers.isEmpty()) {
                    SectionCard {
                        EmptyState("Waiting for jobs…", "Requests for your services within 20 km appear here. Keep the app online.")
                    }
                }
                visibleOffers.forEach { offer -> key(offer.offerId) {
                    val left = (((deadlines[offer.offerId] ?: now) - now) / 1000).coerceAtLeast(0)
                    OfferCard(
                        offer = offer,
                        secondsLeft = left.toInt(),
                        busy = busyOffer == offer.offerId,
                        onAccept = {
                            busyOffer = offer.offerId
                            scope.launch {
                                runCatching { Api.acceptOffer(offer.offerId) }
                                    .onSuccess { jobId -> onOpenJob(jobId) }
                                    .onFailure { error = it.friendly(); offers = offers - offer }
                                busyOffer = null
                            }
                        },
                        onDecline = {
                            scope.launch {
                                runCatching { Api.declineOffer(offer.offerId) }
                                offers = offers - offer
                            }
                        },
                        onOpen = {
                            scope.launch { runCatching { Api.viewOffer(offer.offerId) } }
                        },
                    )
                } }
            }
        }
    }
}

@Composable
private fun OfferCard(
    offer: Offer,
    secondsLeft: Int,
    busy: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onOpen: () -> Unit,
) {
    var tapped by rememberSaveable(offer.offerId) { mutableStateOf(false) }
    val expanded = tapped || offer.opened
    SectionCard(
        if (expanded) Modifier else Modifier.clickable {
            tapped = true
            onOpen()
        },
    ) {
        if (offer.priority) {
            Text(
                if (offer.returningCustomer) "⭐ A returning customer favourited you" else "⭐ Requested you by name",
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(GoldSoft).padding(10.dp),
                color = Gold, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            )
            Text("You get this job first. Others see it after 10 seconds.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (offer.returningCustomer) {
            Tag("Returning customer", OkSoft, Ok)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(offer.jobName, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            Text(rm(offer.offerPrice), fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            "${offer.areaLabel} · %.1f km away".format(offer.distanceKm),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LinearProgressIndicator(progress = { (secondsLeft / 10f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        Text("${secondsLeft}s to accept", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (offer.viewers >= 2) {
            Text("Another worker is looking at this job: decide fast!", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Gold)
        }
        if (!expanded) {
            Text("Tap to view", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        } else {
            offer.note?.let { Text("\"$it\"", fontSize = 14.sp) }
            Text("Fair range ${rm(offer.minPrice)}–${rm(offer.maxPrice).removePrefix("RM ")}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Exact address shows after you accept.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PrimaryButton("Accept job", onClick = onAccept, loading = busy)
            SecondaryButton("Decline", onClick = onDecline, enabled = !busy)
        }
    }
}
