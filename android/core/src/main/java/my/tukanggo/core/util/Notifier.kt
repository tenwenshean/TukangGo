package my.tukanggo.core.util

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import my.tukanggo.core.R
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.AppNotification
import my.tukanggo.core.data.Watch
import my.tukanggo.core.data.liveUpdates

const val EXTRA_JOB_ID = "tukanggo.job_id"

object Notifier {
    const val CHANNEL_JOBS = "jobs"
    const val CHANNEL_LIVE = "live_location"

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_JOBS, "Job updates", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "New jobs, worker arrived, messages and reports"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_LIVE, "Live location", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while your location is shared"
            }
        )
    }

    fun canPost(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun show(ctx: Context, id: Int, title: String, body: String, tap: Intent) {
        if (!canPost(ctx)) return
        val pending = PendingIntent.getActivity(
            ctx, id, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL_JOBS)
            .setSmallIcon(R.drawable.ic_stat_tukanggo)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        NotificationManagerCompat.from(ctx).notify(id, n)
    }
}

/**
 * Listens to the user's rows in the `notifications` table and turns each new one into a
 * phone notification. Works while the app process is alive (the worker app keeps it alive
 * with its location service). Push via FCM for a fully closed app can be added later.
 */
object NotificationCenter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var userId: String? = null

    private val _events = MutableSharedFlow<AppNotification>(extraBufferCapacity = 16)
    /** In-app stream of the same notifications, for banners and instant screen refreshes. */
    val events: SharedFlow<AppNotification> = _events.asSharedFlow()

    fun start(ctx: Context, launchIntent: (Context) -> Intent) {
        val uid = Api.uid() ?: return
        if (job?.isActive == true && userId == uid) return
        stop()
        userId = uid
        val app = ctx.applicationContext
        job = scope.launch {
            var last = runCatching { Api.latestNotificationId() }.getOrDefault(0L)
            liveUpdates(8_000, Watch("notifications", "user_id", uid)).collect {
                val fresh = runCatching { Api.notificationsAfter(last) }.getOrDefault(emptyList())
                fresh.forEach { n ->
                    last = maxOf(last, n.id)
                    _events.tryEmit(n)
                    val tap = launchIntent(app).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        n.jobId?.let { putExtra(EXTRA_JOB_ID, it) }
                    }
                    Notifier.show(app, (n.id % Int.MAX_VALUE).toInt(), n.title, n.body, tap)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        userId = null
    }
}
