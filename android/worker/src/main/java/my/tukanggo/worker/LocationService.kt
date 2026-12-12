package my.tukanggo.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import my.tukanggo.core.R as CoreR
import my.tukanggo.core.data.Api
import my.tukanggo.core.util.Locations
import my.tukanggo.core.util.NotificationCenter
import my.tukanggo.core.util.Notifier

/**
 * Runs while the worker is online or on a job. Sends GPS every ~5 s so the server can match
 * nearby jobs and the customer can watch the worker on the map. Also keeps the app alive so
 * job notifications keep arriving with the screen off.
 */
class LocationService : LifecycleService() {
    private var tracker: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (!Locations.hasPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, Notifier.CHANNEL_LIVE)
            .setSmallIcon(CoreR.drawable.ic_stat_tukanggo)
            .setContentTitle("You're online")
            .setContentText("Sharing your location for nearby jobs and customers")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
        NotificationCenter.start(this) { c -> Intent(c, MainActivity::class.java) }
        if (tracker == null) {
            tracker = lifecycleScope.launch {
                Locations.updates(this@LocationService, 5_000).collect { p ->
                    runCatching { Api.updateMyLocation(p.latitude, p.longitude) }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        tracker?.cancel()
        tracker = null
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 1001

        fun start(ctx: Context) {
            if (Locations.hasPermission(ctx)) {
                ContextCompat.startForegroundService(ctx, Intent(ctx, LocationService::class.java))
            }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, LocationService::class.java))
        }
    }
}
