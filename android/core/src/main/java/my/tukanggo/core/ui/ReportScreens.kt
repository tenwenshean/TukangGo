package my.tukanggo.core.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.Report
import my.tukanggo.core.data.ReportMessage
import my.tukanggo.core.data.Watch
import my.tukanggo.core.data.friendly
import my.tukanggo.core.data.liveUpdates
import my.tukanggo.core.util.compressPhoto
import my.tukanggo.core.util.shortDate
import my.tukanggo.core.util.timeAgo

/** File a report. It goes straight to the TukangGo admin / customer-service site. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewReportScreen(
    jobId: String?,
    categories: List<String>,
    onBack: () -> Unit,
    onSent: (reportId: String) -> Unit,
) {
    val ctx = LocalContext.current
    var category by remember { mutableStateOf<String?>(null) }
    var description by remember { mutableStateOf("") }
    val photos = remember { mutableStateListOf<Uri>() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(3)) { uris ->
        uris.forEach { if (photos.size < 3) photos.add(it) }
    }

    ScreenScaffold(title = "Report a problem", onBack = onBack) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (jobId != null) Banner("This report is linked to your job. Our team sees the job timeline and chat.")
            Text("What happened?", fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { c ->
                    FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c) })
                }
            }
            OutlinedTextField(
                description, { description = it }, Modifier.fillMaxWidth(),
                label = { Text("Describe the problem") }, minLines = 4,
            )
            Text("Photos (optional, up to 3)", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                photos.forEach { uri ->
                    AsyncImage(
                        model = uri, contentDescription = "Attached photo",
                        modifier = Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)).clickable { photos.remove(uri) },
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            if (photos.size < 3) {
                SecondaryButton("Add photos", onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                })
            }
            error?.let { Banner(it, BannerKind.Error) }
            PrimaryButton(
                text = "Send report",
                loading = busy,
                enabled = category != null && description.trim().length >= 5,
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        runCatching {
                            val paths = photos.map { Api.uploadReportPhoto(compressPhoto(ctx, it)) }
                            Api.createReport(jobId, category!!, description, paths)
                        }.onSuccess { onSent(it) }.onFailure { error = it.friendly() }
                        busy = false
                    }
                },
            )
        }
    }
}

@Composable
fun MyReportsScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    var reports by remember { mutableStateOf<List<Report>?>(null) }
    LaunchedEffect(Unit) {
        liveUpdates(10_000, Watch("reports", "reporter_id", Api.uid())).collect {
            runCatching { Api.myReports() }.onSuccess { reports = it }
        }
    }
    ScreenScaffold(title = "My reports", onBack = onBack) { pad ->
        val list = reports
        if (list == null) LoadingBox(Modifier.fillMaxSize().padding(pad))
        else LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (list.isEmpty()) item { EmptyState("No reports", "If something goes wrong on a job, report it from the job screen.") }
            items(list, key = { it.id }) { r ->
                SectionCard(Modifier.clickable { onOpen(r.id) }) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(r.category, fontWeight = FontWeight.Bold)
                        ReportStatusTag(r.status)
                    }
                    Text(r.description, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Updated ${timeAgo(r.updatedAt)} · Ref ${r.id.take(8).uppercase()}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun ReportStatusTag(status: String) {
    when (status) {
        "open" -> Tag("Open")
        "in_progress" -> Tag("In progress", GoldSoft, Gold)
        "resolved" -> Tag("Resolved", OkSoft, Ok)
        else -> Tag("Closed", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Conversation with TukangGo support about one report. */
@Composable
fun ReportThreadScreen(reportId: String, onBack: () -> Unit) {
    var report by remember { mutableStateOf<Report?>(null) }
    var messages by remember { mutableStateOf<List<ReportMessage>>(emptyList()) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reportId) {
        liveUpdates(6_000, Watch("report_messages", "report_id", reportId)).collect {
            runCatching {
                report = Api.report(reportId)
                messages = Api.reportMessages(reportId)
            }
        }
    }

    ScreenScaffold(title = "Report ${reportId.take(8).uppercase()}", onBack = onBack) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                report?.let { r ->
                    item {
                        SectionCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(r.category, fontWeight = FontWeight.Bold)
                                ReportStatusTag(r.status)
                            }
                            Text(r.description)
                            Text("Sent ${shortDate(r.createdAt)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (messages.isEmpty()) item { Banner("Our team usually replies within a working day. Replies appear here and as a notification.") }
                items(messages, key = { it.id }) { m ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.fromAdmin) Arrangement.Start else Arrangement.End) {
                        Column(
                            Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(14.dp))
                                .background(if (m.fromAdmin) GoldSoft else MaterialTheme.colorScheme.primary)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            if (m.fromAdmin) Text("TukangGo support", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Gold)
                            Text(m.body, color = if (m.fromAdmin) Color(0xFF3A2A00) else Color.White)
                        }
                    }
                }
            }
            error?.let { Banner(it, BannerKind.Error, Modifier.padding(horizontal = 16.dp)) }
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Add more details") }, maxLines = 4)
                IconButton(enabled = text.isNotBlank(), onClick = {
                    val body = text
                    text = ""
                    scope.launch {
                        runCatching { Api.sendReportMessage(reportId, body); Api.reportMessages(reportId) }
                            .onSuccess { error = null; messages = it }
                            .onFailure { error = it.friendly(); text = body }
                    }
                }) { Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}
