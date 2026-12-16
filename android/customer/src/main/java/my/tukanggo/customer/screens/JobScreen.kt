package my.tukanggo.customer.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.ENDORSEMENTS
import my.tukanggo.core.data.Job
import my.tukanggo.core.data.JobStatus
import my.tukanggo.core.data.Review
import my.tukanggo.core.data.Tracking
import my.tukanggo.core.data.Watch
import my.tukanggo.core.data.WorkerInfo
import my.tukanggo.core.data.friendly
import my.tukanggo.core.data.liveUpdates
import my.tukanggo.core.ui.Avatar
import my.tukanggo.core.ui.Banner
import my.tukanggo.core.ui.BannerKind
import my.tukanggo.core.ui.LoadingBox
import my.tukanggo.core.ui.MapPin
import my.tukanggo.core.ui.PinKind
import my.tukanggo.core.ui.PrimaryButton
import my.tukanggo.core.ui.RatingText
import my.tukanggo.core.ui.ScreenScaffold
import my.tukanggo.core.ui.SecondaryButton
import my.tukanggo.core.ui.SectionCard
import my.tukanggo.core.ui.StarYellow
import my.tukanggo.core.ui.StepTimeline
import my.tukanggo.core.ui.TukangMap
import my.tukanggo.core.util.Locations
import my.tukanggo.core.util.clockTime
import my.tukanggo.core.util.firstName
import my.tukanggo.core.util.rm
import kotlin.math.roundToInt

@Composable
fun JobScreen(
    jobId: String,
    onBack: () -> Unit,
    onChat: () -> Unit,
    onReport: () -> Unit,
    onRebook: (category: String, workerId: String?) -> Unit,
) {
    val ctx = LocalContext.current
    var job by remember { mutableStateOf<Job?>(null) }
    var tracking by remember { mutableStateOf<Tracking?>(null) }
    var workerInfo by remember { mutableStateOf<WorkerInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(jobId) {
        liveUpdates(4_000, Watch("jobs", "id", jobId), Watch("job_tracking", "job_id", jobId)).collect {
            runCatching {
                val j = Api.job(jobId)
                job = j
                if (j != null && j.isActive) tracking = Api.tracking(jobId)
                // The worker's name/phone come on the job row; only their reputation is fetched.
                val wid = j?.workerId
                if (wid != null && workerInfo?.id != wid) {
                    workerInfo = runCatching { Api.workerInfo(wid) }.getOrNull()
                }
            }.onFailure { error = it.friendly() }
        }
    }

    // Share the customer's own position while the job is active, so the worker can find them.
    val active = job?.isActive == true
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        Locations.updates(ctx, 10_000).collect { p ->
            runCatching { Api.updateCustomerLocation(jobId, p.latitude, p.longitude) }
        }
    }

    ScreenScaffold(
        title = job?.let { JobStatus.label(it.status) } ?: "Your job",
        onBack = onBack,
        actions = { IconButton(onClick = onReport) { Icon(Icons.Filled.Flag, "Report a problem") } },
    ) { pad ->
        val j = job
        if (j == null) {
            if (error != null) Banner(error!!, BannerKind.Error, Modifier.padding(pad).padding(16.dp))
            else LoadingBox(Modifier.fillMaxSize().padding(pad))
            return@ScreenScaffold
        }
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(j.jobName, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Text(rm(j.offerPrice), fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            }
            when (j.status) {
                JobStatus.SEARCHING -> Searching(j, onUpdated = { job = it })
                JobStatus.NO_MATCH -> NoMatch(j, onUpdated = { job = it })
                JobStatus.COMPLETED -> Completed(j, onRebook)
                JobStatus.CANCELLED -> {
                    Banner("This job was cancelled.")
                    SecondaryButton("Book this again", onClick = { onRebook(j.categoryId, null) })
                }
                else -> LiveTracking(j, tracking, workerInfo, onChat, onUpdated = { job = it })
            }
            error?.let { Banner(it, BannerKind.Error) }
            TextButton(onClick = onReport, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Report a problem") }
        }
    }
}

@Composable
private fun Searching(job: Job, onUpdated: (Job) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CircularProgressIndicator(Modifier.size(36.dp))
            Column {
                Text("Finding a worker near ${job.areaLabel}", fontWeight = FontWeight.Bold)
                Text("Licensed and nearby workers are seeing your request now.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (job.preferredWorkerId != null) Banner("Your chosen worker gets the first 10 seconds to accept.", BannerKind.Success)
    }
    SecondaryButton("Cancel request", enabled = !busy, onClick = {
        busy = true
        scope.launch { runCatching { Api.cancelJob(job.id) }.onSuccess(onUpdated); busy = false }
    })
}

@Composable
private fun NoMatch(job: Job, onUpdated: (Job) -> Unit) {
    val scope = rememberCoroutineScope()
    var price by remember(job.id) { mutableFloatStateOf(job.offerPrice.toFloat()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val canRaise = job.offerPrice < job.maxPrice

    Banner(
        if (canRaise) "No worker accepted at ${rm(job.offerPrice)}. Raising your offer helps match better-rated workers faster."
        else "Workers nearby are busy right now. You can search again in a few minutes.",
        BannerKind.Warning,
    )
    if (canRaise) {
        SectionCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("New offer", fontWeight = FontWeight.Bold)
                Text(rm(price.toDouble()), fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, color = MaterialTheme.colorScheme.primary)
            }
            val steps = (((job.maxPrice - job.offerPrice) / 5).roundToInt() - 1).coerceAtLeast(0)
            Slider(
                value = price,
                onValueChange = { price = ((it / 5f).roundToInt() * 5f).coerceIn(job.offerPrice.toFloat(), job.maxPrice.toFloat()) },
                valueRange = job.offerPrice.toFloat()..job.maxPrice.toFloat(),
                steps = steps,
            )
            Text("Up to ${rm(job.maxPrice)} for this job.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    error?.let { Banner(it, BannerKind.Error) }
    PrimaryButton(
        text = if (canRaise && price > job.offerPrice) "Offer ${rm(price.toDouble())} and search again" else "Search again",
        loading = busy,
        onClick = {
            busy = true
            scope.launch {
                runCatching { Api.raiseOffer(job.id, price.toDouble()) }.onSuccess(onUpdated).onFailure { error = it.friendly() }
                busy = false
            }
        },
    )
    SecondaryButton("Cancel request", onClick = {
        scope.launch { runCatching { Api.cancelJob(job.id) }.onSuccess(onUpdated) }
    })
}

@Composable
private fun LiveTracking(
    job: Job,
    tracking: Tracking?,
    info: WorkerInfo?,
    onChat: () -> Unit,
    onUpdated: (Job) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val jobPos = LatLng(job.lat, job.lng)
    val workerPos = tracking?.workerLat?.let { lat -> tracking.workerLng?.let { LatLng(lat, it) } }
    val mePos = tracking?.customerLat?.let { lat -> tracking.customerLng?.let { LatLng(lat, it) } }
    val workerName = job.workerName?.takeIf { it.isNotBlank() }
    val name = firstName(workerName)

    when (job.status) {
        JobStatus.ARRIVED -> Banner("$name has arrived at your place. Please meet them.", BannerKind.Success)
        JobStatus.WORKING -> Banner("$name is working on your job.", BannerKind.Success)
        JobStatus.EN_ROUTE -> workerPos?.let {
            val km = Locations.distanceKm(it, jobPos)
            Banner("$name is on the way · %.1f km · about %d min".format(km, Locations.etaMinutes(km)))
        } ?: Banner("$name is on the way.")
        else -> Banner("$name accepted your job and will start heading over soon.")
    }

    // The map is only shown while the worker is matched and heading to the customer's place.
    if (job.status == JobStatus.ACCEPTED || job.status == JobStatus.EN_ROUTE) {
        TukangMap(
            pins = buildList {
                add(MapPin("job", jobPos, "Job location", PinKind.Job))
                workerPos?.let { add(MapPin("worker", it, name, PinKind.Worker)) }
                mePos?.let { add(MapPin("me", it, "You", PinKind.Customer)) }
            },
            line = if (job.status == JobStatus.EN_ROUTE && workerPos != null) workerPos to jobPos else null,
            modifier = Modifier.fillMaxWidth().height(260.dp),
        )
    }

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(workerName ?: "?", size = 52)
            Column(Modifier.weight(1f)) {
                Text(workerName ?: "Your worker", fontWeight = FontWeight.Bold)
                info?.let { RatingText(it.rating, it.ratingCount); Text("${it.jobsDone} jobs done", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            // Call and chat only exist while the job is in progress.
            if (job.isActive) {
                job.workerPhone?.takeIf { it.isNotBlank() }?.let { phone ->
                    IconButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) }) {
                        Icon(Icons.Filled.Call, "Call", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                IconButton(onClick = onChat) { Icon(Icons.AutoMirrored.Filled.Chat, "Chat", tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }

    SectionCard {
        val labels = listOf("Worker assigned", "On the way", "Arrived", "Working", "Photo proof & done")
        StepTimeline(labels, JobStatus.TIMELINE.indexOf(job.status).coerceAtLeast(0))
        job.acceptedAt?.let { Text("Accepted at ${clockTime(it)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

    if (job.status in setOf(JobStatus.ACCEPTED, JobStatus.EN_ROUTE)) {
        SecondaryButton("Cancel job", onClick = {
            scope.launch { runCatching { Api.cancelJob(job.id) }.onSuccess(onUpdated) }
        })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Completed(job: Job, onRebook: (String, String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var photoUrl by remember { mutableStateOf<String?>(null) }
    var review by remember { mutableStateOf<Review?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var isFavourite by remember { mutableStateOf(false) }
    val name = firstName(job.workerName)

    LaunchedEffect(job.id) {
        job.proofPath?.let { p -> photoUrl = runCatching { Api.signedUrl("proofs", p) }.getOrNull() }
        review = runCatching { Api.review(job.id) }.getOrNull()
        isFavourite = job.workerId != null && runCatching { Api.myFavourites() }.getOrDefault(emptyList()).any { it.workerId == job.workerId }
        loaded = true
    }

    Banner("$name finished the job.", BannerKind.Success)
    Text("Photo proof", fontWeight = FontWeight.SemiBold)
    if (photoUrl != null) {
        AsyncImage(
            model = photoUrl, contentDescription = "Photo proof of the finished job",
            modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop,
        )
    } else {
        LoadingBox(Modifier.fillMaxWidth().height(160.dp))
    }
    if (job.payoutHeld) Banner("You reported a problem on this job. Our team is reviewing it before the worker is paid.", BannerKind.Warning)

    if (!loaded) return
    val r = review
    if (r != null) {
        SectionCard {
            Text("Your review", fontWeight = FontWeight.Bold)
            Row { repeat(5) { i -> Icon(Icons.Filled.Star, null, tint = if (i < r.rating) StarYellow else MaterialTheme.colorScheme.outline) } }
            if (r.endorsements.isNotEmpty()) Text(r.endorsements.joinToString(" · "), fontSize = 13.sp)
            r.comment?.let { Text("\"$it\"", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        job.workerId?.let { wid ->
            OutlinedButton(
                onClick = {
                    scope.launch { runCatching { Api.setFavourite(wid, !isFavourite) }.onSuccess { isFavourite = !isFavourite } }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(if (isFavourite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.size(8.dp))
                Text(if (isFavourite) "In your favourites" else "Add $name to favourites")
            }
            PrimaryButton("Book $name again", onClick = { onRebook(job.categoryId, wid) })
        }
    } else {
        ReviewForm(job, name) { r, fav -> review = r; if (fav) isFavourite = true }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewForm(job: Job, name: String, onDone: (Review, Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var stars by remember { mutableStateOf(0) }
    val picked = remember { mutableStateListOf<String>() }
    var comment by remember { mutableStateOf("") }
    var favourite by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    SectionCard {
        Text("How was $name?", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
            (1..5).forEach { n ->
                IconButton(onClick = { stars = n }) {
                    Icon(Icons.Filled.Star, "$n stars", tint = if (n <= stars) StarYellow else MaterialTheme.colorScheme.outline, modifier = Modifier.size(36.dp))
                }
            }
        }
        Text("Endorse their skills", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ENDORSEMENTS.forEach { e ->
                FilterChip(selected = e in picked, onClick = { if (e in picked) picked.remove(e) else picked.add(e) }, label = { Text(e) })
            }
        }
        OutlinedTextField(comment, { comment = it }, Modifier.fillMaxWidth(), label = { Text("Write a review (optional)") }, minLines = 2)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(favourite, { favourite = it })
            Column {
                Text("Add $name to favourites", fontWeight = FontWeight.SemiBold)
                Text("They get first pick next time you book.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        error?.let { Banner(it, BannerKind.Error) }
        PrimaryButton("Submit review", enabled = stars > 0, loading = busy, onClick = {
            busy = true
            scope.launch {
                runCatching { Api.submitReview(job.id, stars, picked.toList(), comment, favourite) }
                    .onSuccess { onDone(Review(job.id, stars, picked.toList(), comment.ifBlank { null }), favourite) }
                    .onFailure { error = it.friendly() }
                busy = false
            }
        })
    }
}
