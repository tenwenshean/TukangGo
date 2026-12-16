package my.tukanggo.worker.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.Category
import my.tukanggo.core.data.FavouritedBy
import my.tukanggo.core.data.Profile
import my.tukanggo.core.data.WalletEntry
import my.tukanggo.core.data.WalletSummary
import my.tukanggo.core.data.Watch
import my.tukanggo.core.data.WorkerInfo
import my.tukanggo.core.data.friendly
import my.tukanggo.core.data.liveUpdates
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
import my.tukanggo.core.util.NotificationCenter
import my.tukanggo.core.util.rm
import my.tukanggo.core.util.shortDate
import my.tukanggo.core.util.timeAgo
import my.tukanggo.worker.LocationService

@Composable
fun WalletScreen(bottomBar: @Composable () -> Unit) {
    var summary by remember { mutableStateOf(WalletSummary()) }
    var entries by remember { mutableStateOf<List<WalletEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        liveUpdates(15_000, Watch("jobs", "worker_id", Api.uid()), Watch("wallet_entries", "worker_id", Api.uid())).collect {
            runCatching {
                summary = Api.walletSummary()
                entries = Api.walletEntries()
            }
        }
    }
    ScreenScaffold(title = "Wallet", bottomBar = bottomBar) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Text("Available to withdraw", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(rm(summary.available), fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column {
                        Text("On hold", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(rm(summary.held), fontWeight = FontWeight.Bold, color = if (summary.held > 0) Gold else MaterialTheme.colorScheme.onSurface)
                    }
                    Column {
                        Text("Paid out", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(rm(summary.paid), fontWeight = FontWeight.Bold)
                    }
                }
                SecondaryButton("Withdraw to bank (coming with Stripe)", onClick = {}, enabled = false)
            }
            Text("History", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            val lines = remember(entries) { historyLines(entries) }
            if (lines.isEmpty()) EmptyState("No earnings yet", "Finish a job with photo proof and it shows here.")
            lines.forEach { e ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(e.title, fontWeight = FontWeight.SemiBold)
                        Text(shortDate(e.createdAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            (if (e.amount >= 0) "+" else "−") + rm(kotlin.math.abs(e.amount)),
                            fontWeight = FontWeight.Bold,
                            color = if (e.amount >= 0) Ok else MaterialTheme.colorScheme.onSurface,
                        )
                        when (e.status) {
                            "pending" -> Tag("Pending")
                            "held" -> Tag("On hold", GoldSoft, Gold)
                            "available" -> Tag("Available", OkSoft, Ok)
                            else -> Tag("Paid", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

private data class HistoryLine(val title: String, val amount: Double, val status: String, val createdAt: String)

/**
 * One line per job with its net amount (all entries sharing the job id summed); entries
 * without a job (e.g. payouts) stay as their own lines. Keeps the newest-first order.
 */
private fun historyLines(entries: List<WalletEntry>): List<HistoryLine> {
    val out = mutableListOf<HistoryLine>()
    val seenJobs = mutableSetOf<String>()
    entries.forEach { e ->
        val jobId = e.jobId
        if (jobId == null) {
            out += HistoryLine(e.note ?: e.kind.replace('_', ' '), e.amount, e.status, e.createdAt)
        } else if (seenJobs.add(jobId)) {
            val group = entries.filter { it.jobId == jobId }
            val main = group.firstOrNull { it.kind != "platform_fee" && it.amount >= 0 } ?: group.first()
            out += HistoryLine(
                title = main.note ?: group.firstNotNullOfOrNull { it.note } ?: "Job",
                amount = group.sumOf { it.amount },
                status = main.status,
                createdAt = main.createdAt,
            )
        }
    }
    return out
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(profile: Profile, bottomBar: @Composable () -> Unit, onReports: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<WorkerInfo?>(null) }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var fans by remember { mutableStateOf<List<FavouritedBy>>(emptyList()) }
    var name by remember { mutableStateOf(profile.fullName) }
    var saved by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        // Separate calls: these come from different Supabase projects, so one failing
        // shouldn't hide the rest of the profile.
        runCatching { info = Api.workerInfo(profile.id) }
        runCatching { categories = Api.categories() }
        runCatching { fans = Api.whoFavouritedMe() }
    }

    ScreenScaffold(title = "Profile", bottomBar = bottomBar) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Text(profile.fullName, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                info?.let {
                    RatingText(it.rating, it.ratingCount)
                    Text("${it.jobsDone} jobs done", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            SectionCard {
                Text("⭐ Favourited by ${fans.size} customer${if (fans.size == 1) "" else "s"}", fontWeight = FontWeight.Bold)
                Text("These customers' new jobs come to you first.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                fans.take(10).forEach { Text("${it.customerName} · ${timeAgo(it.since)}", fontSize = 14.sp) }
            }
            SectionCard {
                Text("My services", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    info?.categories?.forEach { id -> Tag(categories.firstOrNull { it.id == id }?.name ?: id) }
                }
                Text("Licences approved", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                val lic = info?.licences.orEmpty()
                if (lic.isEmpty()) Text("None yet. Jobs marked \"Licensed workers only\" need an approved licence. Send it to support via My reports > App problem for now.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { lic.forEach { Tag(it.uppercase(), OkSoft, Ok) } }
            }
            SectionCard {
                Text("Contact details", fontWeight = FontWeight.Bold)
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Full name") }, singleLine = true)
                Text("Mobile number", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(profile.phone.orEmpty(), fontWeight = FontWeight.SemiBold)
                    Tag("Verified", OkSoft, Ok)
                }
                saved?.let { Banner(it, BannerKind.Success) }
                PrimaryButton("Save", onClick = {
                    scope.launch { saved = runCatching { Api.updateProfile(name, profile.phone.orEmpty()) }.fold({ "Saved" }, { it.friendly() }) }
                })
            }
            SecondaryButton("My reports", onClick = onReports)
            TextButton(onClick = {
                scope.launch {
                    runCatching { Api.setOnline(false) }
                    LocationService.stop(ctx)
                    NotificationCenter.stop()
                    runCatching { Api.signOut() }
                }
            }) {
                Icon(Icons.AutoMirrored.Filled.Logout, null)
                Spacer(Modifier.size(8.dp))
                Text("Go offline and sign out")
            }
        }
    }
}
