package my.tukanggo.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.ChatMessage
import my.tukanggo.core.data.Watch
import my.tukanggo.core.data.friendly
import my.tukanggo.core.data.liveUpdates
import my.tukanggo.core.util.clockTime

/** Chat between the customer and the worker on one job. Shared by both apps. */
@Composable
fun ChatScreen(jobId: String, title: String, onBack: () -> Unit) {
    val me = Api.uid()
    var messages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Chat is only open while the job is in progress (accepted → working). The server enforces it too.
    var open by remember { mutableStateOf(true) }

    LaunchedEffect(jobId) {
        liveUpdates(3_000, Watch("messages", "job_id", jobId), Watch("jobs", "id", jobId)).collect {
            runCatching { Api.messages(jobId) }.onSuccess { messages = it }
            runCatching { Api.job(jobId) }.onSuccess { j -> if (j != null) open = j.isActive }
        }
    }
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.lastIndex) }

    ScreenScaffold(title = title, onBack = onBack) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                state = list,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (messages.isEmpty()) item { EmptyState("No messages yet", "Say hi and confirm the details of the job.") }
                items(messages, key = { it.id }) { m ->
                    val mine = m.senderId == me
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        Column(
                            Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(14.dp))
                                .background(if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(m.body, color = if (mine) Color.White else MaterialTheme.colorScheme.onSurface)
                            Text(
                                clockTime(m.createdAt), fontSize = 11.sp,
                                color = if (mine) Color.White.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            error?.let { Banner(it, BannerKind.Error, Modifier.padding(horizontal = 12.dp)) }
            if (!open) {
                Banner(
                    "This job has ended, so the chat is closed.",
                    modifier = Modifier.navigationBarsPadding().padding(12.dp),
                )
                return@Column
            }
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    text, { text = it }, Modifier.weight(1f),
                    placeholder = { Text("Message") }, maxLines = 4, shape = RoundedCornerShape(14.dp),
                )
                IconButton(
                    enabled = text.isNotBlank(),
                    onClick = {
                        val body = text
                        text = ""
                        scope.launch {
                            runCatching { Api.sendMessage(jobId, body); Api.messages(jobId) }
                                .onSuccess { error = null; messages = it }
                                .onFailure { error = it.friendly(); text = body }
                        }
                    },
                ) { Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}
