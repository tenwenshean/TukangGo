package my.tukanggo.worker.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.Context
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.Job
import my.tukanggo.core.data.JobStatus
import my.tukanggo.core.data.Tracking
import my.tukanggo.core.data.Watch
import my.tukanggo.core.data.friendly
import my.tukanggo.core.data.liveUpdates
import my.tukanggo.core.ui.Avatar
import my.tukanggo.core.ui.Banner
import my.tukanggo.core.ui.BannerKind
import my.tukanggo.core.ui.LoadingBox
import my.tukanggo.core.ui.MapPin
import my.tukanggo.core.ui.PinKind
import my.tukanggo.core.ui.PrimaryButton
import my.tukanggo.core.ui.ScreenScaffold
import my.tukanggo.core.ui.SecondaryButton
import my.tukanggo.core.ui.SectionCard
import my.tukanggo.core.ui.StepTimeline
import my.tukanggo.core.ui.SwipeToConfirm
import my.tukanggo.core.ui.TukangMap
import my.tukanggo.core.util.Locations
import my.tukanggo.core.util.compressPhoto
import my.tukanggo.core.util.newPhotoUri
import my.tukanggo.core.util.rm
import my.tukanggo.worker.LocationService

@Composable
fun ActiveJobScreen(jobId: String, onBack: () -> Unit, onChat: () -> Unit, onReport: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var tracking by remember { mutableStateOf<Tracking?>(null) }
    var me by remember { mutableStateOf<LatLng?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(jobId) {
        LocationService.start(ctx) // keep sending GPS to the customer during the job
        liveUpdates(5_000, Watch("jobs", "id", jobId), Watch("job_tracking", "job_id", jobId)).collect {
            runCatching {
                val j = Api.job(jobId)
                job = j
                if (j != null && j.isActive) tracking = Api.tracking(jobId)
                // Job finished or cancelled elsewhere: forget any saved proof photo for it.
                if (j != null && !j.isActive && pendingProofJob(ctx) == jobId) clearPendingProof(ctx)
            }.onFailure { error = it.friendly() }
        }
    }
    LaunchedEffect(Unit) { Locations.updates(ctx, 5_000).collect { me = it } }

    fun move(status: String) {
        busy = true; error = null
        scope.launch {
            runCatching { Api.updateStatus(jobId, status) }.onSuccess { job = it }.onFailure { error = it.friendly() }
            busy = false
        }
    }

    ScreenScaffold(
        title = job?.let { JobStatus.label(it.status) } ?: "Job",
        onBack = onBack,
        actions = { IconButton(onClick = onReport) { Icon(Icons.Filled.Flag, "Report a problem") } },
    ) { pad ->
        val j = job
        if (j == null) {
            LoadingBox(Modifier.fillMaxSize().padding(pad))
            return@ScreenScaffold
        }
        val jobPos = LatLng(j.lat, j.lng)
        val customerPos = tracking?.customerLat?.let { lat -> tracking?.customerLng?.let { LatLng(lat, it) } }
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(j.jobName, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Text(rm(j.offerPrice), fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            }

            // Map only while matched and heading to the customer.
            if (j.status == JobStatus.ACCEPTED || j.status == JobStatus.EN_ROUTE) {
                TukangMap(
                    pins = buildList {
                        add(MapPin("job", jobPos, "Job address", PinKind.Job))
                        me?.let { add(MapPin("me", it, "You", PinKind.Worker)) }
                        customerPos?.let { add(MapPin("customer", it, "Customer", PinKind.Customer)) }
                    },
                    line = if (j.status == JobStatus.EN_ROUTE) me?.let { it to jobPos } else null,
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                )
                me?.let {
                    val km = Locations.distanceKm(it, jobPos)
                    Text("%.1f km to the job · about %d min".format(km, Locations.etaMinutes(km)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // The customer's name and phone are copied onto the job row (separate projects).
                    val customerName = j.customerName.takeIf { it.isNotBlank() }
                    Avatar(customerName ?: "?")
                    Column(Modifier.weight(1f)) {
                        Text(customerName ?: "Customer", fontWeight = FontWeight.Bold)
                        Text("Customer", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // Contact only while the job is active; afterwards there's no way to reach the customer.
                    if (j.isActive) {
                        j.customerPhone?.takeIf { it.isNotBlank() }?.let { phone ->
                            IconButton(onClick = { dial(ctx, phone) }) {
                                Icon(Icons.Filled.Call, "Call customer", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        IconButton(onClick = onChat) { Icon(Icons.AutoMirrored.Filled.Chat, "Chat", tint = MaterialTheme.colorScheme.primary) }
                    }
                }
                Text("Full address", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(j.addressFull, fontWeight = FontWeight.SemiBold)
                j.note?.let { Text("\"$it\"", fontSize = 14.sp) }
                if (j.isActive) {
                    TextButton(onClick = {
                        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${j.lat},${j.lng}"))
                        try {
                            ctx.startActivity(nav)
                        } catch (_: ActivityNotFoundException) {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${j.lat},${j.lng}?q=${j.lat},${j.lng}")))
                        }
                    }) {
                        Icon(Icons.Filled.Navigation, null)
                        Text("  Navigate with Google Maps")
                    }
                }
            }

            SectionCard {
                StepTimeline(
                    listOf("Accepted", "On the way", "Arrived", "Working", "Photo proof & done"),
                    JobStatus.TIMELINE.indexOf(j.status).coerceAtLeast(0),
                )
            }

            error?.let { Banner(it, BannerKind.Error) }

            when (j.status) {
                JobStatus.ACCEPTED -> {
                    val phone = j.customerPhone?.takeIf { it.isNotBlank() }
                    Text("Call the customer to confirm, then you're on your way.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(
                        onClick = {
                            phone?.let { dial(ctx, it) }
                            move(JobStatus.EN_ROUTE)
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                        } else {
                            if (phone != null) {
                                Icon(Icons.Filled.Call, null)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (phone != null) "Call customer" else "Start heading over", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                    }
                }
                JobStatus.EN_ROUTE -> {
                    Text("When you reach the customer:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SwipeToConfirm("Swipe to confirm arrival", enabled = !busy, onConfirmed = { move(JobStatus.ARRIVED) })
                }
                JobStatus.ARRIVED -> PrimaryButton("Start work", loading = busy, onClick = { move(JobStatus.WORKING) })
                JobStatus.WORKING -> ProofSection(j) { job = it }
                JobStatus.COMPLETED -> {
                    Banner(
                        if (j.payoutHeld) "The customer reported a problem. Your payout is on hold while TukangGo reviews it."
                        else "Job complete. ${rm(j.offerPrice * 0.9)} has been added to your wallet.",
                        if (j.payoutHeld) BannerKind.Warning else BannerKind.Success,
                    )
                    PrimaryButton("Back to jobs", onClick = onBack)
                }
                JobStatus.CANCELLED -> {
                    Banner("The customer cancelled this job.", BannerKind.Warning)
                    PrimaryButton("Back to jobs", onClick = onBack)
                }
            }
        }
    }
}

private fun dial(ctx: Context, phone: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
    } catch (_: ActivityNotFoundException) {
    }
}

/**
 * The camera app can make Android destroy the worker app. The pending photo is kept in these
 * prefs ("job_<id>" -> uri) so the app can come back to the job and pick up the photo.
 */
internal const val PROOF_PREFS = "proof_photo"

/** Job id with a proof photo waiting, if any (used by MainActivity to reopen that job). */
internal fun pendingProofJob(ctx: Context): String? =
    ctx.getSharedPreferences(PROOF_PREFS, Context.MODE_PRIVATE).all.keys
        .firstOrNull { it.startsWith("job_") }?.removePrefix("job_")

private fun savePendingProof(ctx: Context, jobId: String, uri: Uri) {
    ctx.getSharedPreferences(PROOF_PREFS, Context.MODE_PRIVATE).edit()
        .clear().putString("job_$jobId", uri.toString()).apply()
}

private fun clearPendingProof(ctx: Context) {
    ctx.getSharedPreferences(PROOF_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
}

private fun hasBytes(ctx: Context, uri: Uri): Boolean =
    runCatching { (ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L) > 0L }.getOrDefault(false)

/** The worker must add a photo of the finished work before the job can be completed. */
@Composable
private fun ProofSection(job: Job, onCompleted: (Job) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingCamera by rememberSaveable { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Coming back after the app was killed while the camera was open: pick up the saved photo.
    LaunchedEffect(job.id) {
        if (photo == null) {
            val saved = ctx.getSharedPreferences(PROOF_PREFS, Context.MODE_PRIVATE).getString("job_${job.id}", null)
            val uri = saved?.let(Uri::parse)
            if (uri != null) {
                pendingCamera = uri
                if (hasBytes(ctx, uri)) photo = uri
            }
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingCamera
        // "ok" can be lost when the app was recreated; accept the file if the camera wrote it.
        if (uri != null && (ok || hasBytes(ctx, uri))) photo = uri
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) photo = uri
    }

    SectionCard {
        Text("Photo proof", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(
            "Take a clear photo of the finished work. The customer sees it, and you get paid once it's uploaded.",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        photo?.let {
            AsyncImage(
                model = it, contentDescription = "Your proof photo",
                modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Crop,
            )
        }
        SecondaryButton(if (photo == null) "Take photo" else "Retake photo", onClick = {
            val uri = newPhotoUri(ctx)
            pendingCamera = uri
            savePendingProof(ctx, job.id, uri)
            camera.launch(uri)
        })
        SecondaryButton("Choose from gallery", onClick = {
            gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        })
        error?.let { Banner(it, BannerKind.Error) }
        PrimaryButton(
            text = "Upload photo & complete job",
            enabled = photo != null,
            loading = busy,
            onClick = {
                val uri = photo ?: return@PrimaryButton
                busy = true; error = null
                scope.launch {
                    runCatching {
                        val path = Api.uploadProof(job.id, compressPhoto(ctx, uri))
                        Api.completeJob(job.id, path)
                    }.onSuccess {
                        clearPendingProof(ctx)
                        onCompleted(it)
                    }.onFailure { error = it.friendly() }
                    busy = false
                }
            },
        )
    }
}
