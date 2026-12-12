package my.tukanggo.core.data

import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.util.UUID

/** Which table (and optionally which rows) to listen to. */
data class Watch(val table: String, val column: String? = null, val value: String? = null)

private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Emits whenever a matching row changes in the database (Supabase Realtime). */
fun tableChanges(watch: Watch): Flow<Unit> = callbackFlow {
    val channel = Backend.client.channel("${watch.table}-${watch.value ?: "all"}-${UUID.randomUUID()}")
    val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
        table = watch.table
        if (watch.column != null && watch.value != null) {
            filter(watch.column, FilterOperator.EQ, watch.value)
        }
    }
    val collector = launch { changes.collect { trySend(Unit) } }
    channel.subscribe()
    awaitClose {
        collector.cancel()
        cleanupScope.launch { runCatching { Backend.client.realtime.removeChannel(channel) } }
    }
}

/**
 * Emits once straight away, then on every realtime change, and also every [pollMs] as a
 * safety net in case realtime is not connected. Collect it and reload your data.
 */
fun liveUpdates(pollMs: Long, vararg watches: Watch): Flow<Unit> {
    val ticker = flow {
        while (true) {
            emit(Unit)
            delay(pollMs)
        }
    }
    val realtime = watches.map { w -> tableChanges(w).catch { /* fall back to polling */ } }
    return merge(ticker, *realtime.toTypedArray()).conflate()
}
