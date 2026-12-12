package my.tukanggo.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberMarkerState
import my.tukanggo.core.BuildConfig
import my.tukanggo.core.util.DEFAULT_CENTER
import java.util.Locale

enum class PinKind(val hue: Float) {
    Job(BitmapDescriptorFactory.HUE_ORANGE),
    Worker(BitmapDescriptorFactory.HUE_AZURE),
    Customer(BitmapDescriptorFactory.HUE_GREEN),
}

data class MapPin(val key: String, val position: LatLng, val title: String, val kind: PinKind)

/**
 * Google map with pins, an optional "approximate area" circle (used before a worker accepts)
 * and an optional line between two points. Falls back to a text box when no Maps key is set.
 */
@Composable
fun TukangMap(
    pins: List<MapPin>,
    modifier: Modifier = Modifier,
    approxArea: LatLng? = null,
    approxRadiusMeters: Double = 900.0,
    line: Pair<LatLng, LatLng>? = null,
    onMapClick: ((LatLng) -> Unit)? = null,
) {
    if (!BuildConfig.MAPS_ENABLED) {
        MapPlaceholder(pins, approxArea, modifier)
        return
    }
    val start = pins.firstOrNull()?.position ?: approxArea ?: DEFAULT_CENTER
    val camera = rememberCameraPositionState { position = CameraPosition.fromLatLngZoom(start, 14f) }
    var loaded by remember { mutableStateOf(false) }

    // Re-frame the camera when pins are added/removed (not on every small GPS move).
    val frameKey = pins.map { it.key } + listOfNotNull(approxArea?.toString())
    LaunchedEffect(loaded, frameKey) {
        if (!loaded) return@LaunchedEffect
        runCatching {
            val points = pins.map { it.position } + listOfNotNull(approxArea)
            when {
                points.size >= 2 -> {
                    val b = LatLngBounds.builder().apply { points.forEach { include(it) } }.build()
                    camera.animate(CameraUpdateFactory.newLatLngBounds(b, 140), 600)
                }
                points.size == 1 -> camera.animate(CameraUpdateFactory.newLatLngZoom(points[0], if (approxArea != null) 14f else 16f), 600)
            }
        }
    }

    GoogleMap(
        modifier = modifier.clip(RoundedCornerShape(16.dp)),
        cameraPositionState = camera,
        uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false, myLocationButtonEnabled = false),
        onMapLoaded = { loaded = true },
        onMapClick = { onMapClick?.invoke(it) },
    ) {
        approxArea?.let {
            Circle(
                center = it,
                radius = approxRadiusMeters,
                fillColor = Color(0x33F25C05),
                strokeColor = Color(0xAAF25C05),
                strokeWidth = 3f,
            )
        }
        line?.let { (a, b) ->
            Polyline(points = listOf(a, b), color = Color(0xFFF25C05), width = 10f)
        }
        pins.forEach { pin ->
            key(pin.key) {
                val state = rememberMarkerState(key = pin.key, position = pin.position)
                LaunchedEffect(pin.position) { state.position = pin.position }
                Marker(
                    state = state,
                    title = pin.title,
                    icon = BitmapDescriptorFactory.defaultMarker(pin.kind.hue),
                )
            }
        }
    }
}

@Composable
private fun MapPlaceholder(pins: List<MapPin>, approxArea: LatLng?, modifier: Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFFDFE6DD)).padding(14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column {
            Text("Map preview (add MAPS_API_KEY to show Google Maps)", fontSize = 12.sp, color = Color(0xFF39433A))
            approxArea?.let {
                Text("Area: around %.2f, %.2f".format(Locale.US, it.latitude, it.longitude), fontSize = 13.sp, color = Color(0xFF17191C))
            }
            pins.forEach {
                Text(
                    "• ${it.title}: %.5f, %.5f".format(Locale.US, it.position.latitude, it.position.longitude),
                    fontSize = 13.sp,
                    color = Color(0xFF17191C),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
