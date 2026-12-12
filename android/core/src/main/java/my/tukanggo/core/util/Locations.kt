package my.tukanggo.core.util

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Kuala Lumpur, used when no GPS fix is available yet. */
val DEFAULT_CENTER = LatLng(3.1390, 101.6869)

val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

object Locations {

    fun hasPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun current(ctx: Context): LatLng? {
        if (!hasPermission(ctx)) return null
        val client = LocationServices.getFusedLocationProviderClient(ctx)
        return runCatching {
            val loc = client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await()
                ?: client.lastLocation.await()
            loc?.let { LatLng(it.latitude, it.longitude) }
        }.getOrNull()
    }

    /** Live GPS updates while collected. */
    @SuppressLint("MissingPermission")
    fun updates(ctx: Context, intervalMs: Long = 5_000): Flow<LatLng> = callbackFlow {
        if (!hasPermission(ctx)) {
            close()
            return@callbackFlow
        }
        val client = LocationServices.getFusedLocationProviderClient(ctx)
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { trySend(LatLng(it.latitude, it.longitude)) }
            }
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(intervalMs / 2)
            .build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        awaitClose { client.removeLocationUpdates(callback) }
    }

    /**
     * Returns (brief area, full address). The brief area is what workers see before accepting,
     * e.g. "SS2, Petaling Jaya".
     */
    @Suppress("DEPRECATION")
    suspend fun describe(ctx: Context, point: LatLng): Pair<String, String> = withContext(Dispatchers.IO) {
        val fallbackArea = "Near %.2f, %.2f".format(Locale.US, point.latitude, point.longitude)
        if (!Geocoder.isPresent()) return@withContext fallbackArea to ""
        runCatching {
            val a = Geocoder(ctx, Locale.getDefault()).getFromLocation(point.latitude, point.longitude, 1)?.firstOrNull()
            if (a == null) {
                fallbackArea to ""
            } else {
                val area = listOfNotNull(a.subLocality, a.locality ?: a.subAdminArea)
                    .distinct().joinToString(", ").ifBlank { a.adminArea ?: fallbackArea }
                area to (a.getAddressLine(0) ?: "")
            }
        }.getOrDefault(fallbackArea to "")
    }

    fun distanceKm(a: LatLng, b: LatLng): Double {
        val r = 6371.0
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLng = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(a.latitude)) * cos(Math.toRadians(b.latitude)) * sin(dLng / 2).pow(2)
        return 2 * r * asin(sqrt(h.coerceAtMost(1.0)))
    }

    /** Rough city-traffic ETA: 25 km/h plus 2 minutes. */
    fun etaMinutes(km: Double): Int = (km / 25.0 * 60).toInt() + 2
}
