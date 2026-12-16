package my.tukanggo.customer.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.alpha
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.Category
import my.tukanggo.core.data.Favourite
import my.tukanggo.core.data.Job
import my.tukanggo.core.data.JobStatus
import my.tukanggo.core.data.Profile
import my.tukanggo.core.data.Watch
import my.tukanggo.core.data.friendly
import my.tukanggo.core.data.liveUpdates
import my.tukanggo.core.ui.Avatar
import my.tukanggo.core.ui.Banner
import my.tukanggo.core.ui.BannerKind
import my.tukanggo.core.ui.EmptyState
import my.tukanggo.core.ui.Gold
import my.tukanggo.core.ui.GoldSoft
import my.tukanggo.core.ui.LoadingBox
import my.tukanggo.core.ui.Ok
import my.tukanggo.core.ui.OkSoft
import my.tukanggo.core.ui.PrimaryButton
import my.tukanggo.core.ui.RatingText
import my.tukanggo.core.ui.ScreenScaffold
import my.tukanggo.core.ui.SecondaryButton
import my.tukanggo.core.ui.SectionCard
import my.tukanggo.core.ui.Tag
import my.tukanggo.core.ui.categoryIcon
import my.tukanggo.core.util.firstName
import my.tukanggo.core.util.rm
import my.tukanggo.core.util.shortDate
import my.tukanggo.core.util.timeAgo

@Composable
fun HomeScreen(
    profile: Profile,
    bottomBar: @Composable () -> Unit,
    onCategory: (String) -> Unit,
    onOpenJob: (String) -> Unit,
    onBookAgain: (workerId: String, category: String) -> Unit,
) {
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var jobs by remember { mutableStateOf<List<Job>>(emptyList()) }
    var favourites by remember { mutableStateOf<List<Favourite>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { categories = Api.categories(); favourites = Api.myFavourites() }.onFailure { error = it.friendly() }
    }
    LaunchedEffect(Unit) {
        liveUpdates(8_000, Watch("jobs", "customer_id", profile.id)).collect {
            runCatching { Api.myJobsAsCustomer() }.onSuccess { jobs = it; error = null }
        }
    }
    val current = jobs.filter { it.status in setOf(JobStatus.SEARCHING, JobStatus.NO_MATCH) || it.isActive }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var nudge by remember { mutableStateOf(false) }
    val placeReady = BookingPlace.confirmed

    // Services and "Book again" need a confirmed location first: scroll back up to step 1 and say so.
    fun needsPlace(action: () -> Unit) {
        if (BookingPlace.confirmed) action()
        else { nudge = true; scope.launch { scroll.animateScrollTo(0) } }
    }

    ScreenScaffold(title = "TukangGo", bottomBar = bottomBar) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(scroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Hi ${firstName(profile.fullName)}, what needs fixing today?", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            error?.let { Banner(it, BannerKind.Error) }

            current.forEach { job -> CurrentJobCard(job) { onOpenJob(job.id) } }

            // Step 1: where
            StepHeader(1, "Where do you need help?", done = placeReady)
            if (nudge && !placeReady) Banner("Set your location first, then choose a service.", BannerKind.Warning)
            LocationStep(onConfirmed = { nudge = false })

            // Step 2: what
            StepHeader(2, "What needs fixing?", active = placeReady)
            if (!placeReady) {
                Text(
                    "Confirm your location above to choose a service.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (categories.isEmpty() && error == null) LoadingBox(Modifier.fillMaxWidth().height(120.dp))
            categories.chunked(4).forEach { row ->
                Row(Modifier.alpha(if (placeReady) 1f else 0.45f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { c ->
                        Card(
                            onClick = { needsPlace { onCategory(c.id) } },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Icon(categoryIcon(c.icon), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                                Spacer(Modifier.height(6.dp))
                                Text(c.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1)
                            }
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }

            if (favourites.isNotEmpty()) {
                Text("Your favourite workers", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("They get first pick when you book them again.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                favourites.take(3).forEach { f -> FavouriteRow(f) { w, cat -> needsPlace { onBookAgain(w, cat) } } }
            }
        }
    }
}

@Composable
private fun CurrentJobCard(job: Job, onClick: () -> Unit) {
    SectionCard(Modifier.clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(job.jobName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            StatusTag(job.status)
        }
        Text("${rm(job.offerPrice)} · ${job.areaLabel}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Text("Tap to open", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun StatusTag(status: String) {
    when (status) {
        JobStatus.COMPLETED -> Tag(JobStatus.label(status), OkSoft, Ok)
        JobStatus.CANCELLED -> Tag(JobStatus.label(status), MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        JobStatus.NO_MATCH -> Tag(JobStatus.label(status), GoldSoft, Gold)
        else -> Tag(JobStatus.label(status))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FavouriteRow(f: Favourite, onBookAgain: (String, String) -> Unit) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(f.fullName)
            Column(Modifier.weight(1f)) {
                Text(f.fullName, fontWeight = FontWeight.Bold)
                RatingText(f.rating, f.ratingCount)
                Text(if (f.online) "Online now" else "Offline", fontSize = 12.sp, color = if (f.online) Ok else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("Book again for:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            f.categories.forEach { cat ->
                AssistChip(
                    onClick = { onBookAgain(f.workerId, cat) },
                    label = { Text(categoryName(cat)) },
                    leadingIcon = { Icon(categoryIcon(cat), null, Modifier.size(18.dp)) },
                )
            }
        }
    }
}

fun categoryName(id: String): String = when (id) {
    "plumb" -> "Plumbing"; "elec" -> "Electrical"; "clean" -> "Cleaning"; "move" -> "Moving"
    "ac" -> "Aircon"; "handy" -> "Handyman"; "reno" -> "Renovation"; "paint" -> "Painting"
    else -> id
}

@Composable
fun OrdersScreen(bottomBar: @Composable () -> Unit, onOpen: (String) -> Unit) {
    var jobs by remember { mutableStateOf<List<Job>?>(null) }
    LaunchedEffect(Unit) {
        liveUpdates(10_000, Watch("jobs", "customer_id", Api.uid())).collect {
            runCatching { Api.myJobsAsCustomer() }.onSuccess { jobs = it }
        }
    }
    ScreenScaffold(title = "My orders", bottomBar = bottomBar) { pad ->
        val list = jobs
        if (list == null) LoadingBox(Modifier.fillMaxSize().padding(pad))
        else LazyColumn(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (list.isEmpty()) item { EmptyState("No orders yet", "Book your first job from Home. It shows here with its photo proof.") }
            items(list, key = { it.id }) { job ->
                SectionCard(Modifier.clickable { onOpen(job.id) }) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(job.jobName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(rm(job.offerPrice), fontWeight = FontWeight.Bold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusTag(job.status)
                        Text(shortDate(job.createdAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun FavouritesScreen(bottomBar: @Composable () -> Unit, onBookAgain: (String, String) -> Unit) {
    var favs by remember { mutableStateOf<List<Favourite>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { favs = runCatching { Api.myFavourites() }.getOrDefault(emptyList()) }
    ScreenScaffold(title = "Favourite workers", bottomBar = bottomBar) { pad ->
        val list = favs
        if (list == null) LoadingBox(Modifier.fillMaxSize().padding(pad))
        else LazyColumn(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Banner("When you book a favourite, they get the job alone for the first 15 seconds and see that you favourited them.")
            }
            if (list.isEmpty()) item { EmptyState("No favourites yet", "After a job, tap the heart on the review screen to add the worker here.") }
            items(list, key = { it.workerId }) { f ->
                Column {
                    FavouriteRow(f, onBookAgain)
                    TextButton(onClick = {
                        scope.launch {
                            runCatching { Api.setFavourite(f.workerId, false) }
                            favs = runCatching { Api.myFavourites() }.getOrDefault(emptyList())
                        }
                    }) { Text("Remove from favourites") }
                }
            }
        }
    }
}

@Composable
fun AccountScreen(profile: Profile, bottomBar: @Composable () -> Unit, onReports: () -> Unit) {
    var name by remember { mutableStateOf(profile.fullName) }
    var saved by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    ScreenScaffold(title = "Account", bottomBar = bottomBar) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Text("Profile", fontWeight = FontWeight.Bold)
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Full name") }, singleLine = true)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Mobile number", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(profile.phone.orEmpty().ifBlank { "—" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        if (profile.phoneVerified) Tag("Verified", OkSoft, Ok)
                    }
                }
                saved?.let { Banner(it, BannerKind.Success) }
                PrimaryButton("Save", loading = busy, onClick = {
                    busy = true
                    scope.launch {
                        saved = runCatching { Api.updateProfile(name, profile.phone.orEmpty()) }.fold({ "Saved" }, { it.friendly() })
                        busy = false
                    }
                })
            }
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.CreditCard, null, tint = MaterialTheme.colorScheme.primary)
                    Text("Payment method", fontWeight = FontWeight.Bold)
                }
                Text(
                    "Card and FPX payments (Stripe) are coming in a later version. For now, jobs are booked without payment.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp,
                )
                SecondaryButton("Link a card (coming soon)", onClick = {}, enabled = false)
            }
            SecondaryButton("My reports", onClick = onReports)
            TextButton(onClick = { scope.launch { runCatching { Api.signOut() } } }) {
                Icon(Icons.AutoMirrored.Filled.Logout, null)
                Spacer(Modifier.size(8.dp))
                Text("Sign out")
            }
            Text("Signed in as ${profile.fullName}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
