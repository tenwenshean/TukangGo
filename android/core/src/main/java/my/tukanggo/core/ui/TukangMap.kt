package my.tukanggo.core.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Marker as OsmMarker
import org.osmdroid.views.overlay.Polyline as OsmPolyline
import java.io.File

enum class PinKind(val hue: Float) {
    Job(BitmapDescriptorFactory.HUE_ORANGE),
    Worker(BitmapDescriptorFactory.HUE_AZURE),
    Customer(BitmapDescriptorFactory.HUE_GREEN),
}

data class MapPin(val key: String, val position: LatLng, val title: String, val kind: PinKind)

/**
 * Map with pins, an optional "approximate area" circle (used before a worker accepts)
 * and an optional line between two points. [onMapClick] (when not null) receives taps on the map,
 * which is how customers move their job pin.
 *
 * - When `MAPS_API_KEY` is set in local.properties (BuildConfig.MAPS_ENABLED), this draws Google Maps.
 * - Otherwise it draws OpenStreetMap tiles through osmdroid: free, no API key needed.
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
        OsmMap(pins, modifier, approxArea, approxRadiusMeters, line, onMapClick)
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

// ---------------------------------------------------------------------------------------------
// OpenStreetMap (osmdroid) fallback: used when no Google Maps key is configured.
// ---------------------------------------------------------------------------------------------

private const val OSM_DEFAULT_ZOOM = 16.0
private const val OSM_AREA_ZOOM = 14.0
private const val OSM_MAX_FIT_ZOOM = 17.0

@Volatile private var osmConfigured = false

/** One-time osmdroid setup: user agent (required by the OSM tile policy) and a cache-dir tile cache. */
private fun ensureOsmConfigured(ctx: Context) {
    if (osmConfigured) return
    synchronized(PinKind::class.java) {
        if (osmConfigured) return
        val app = ctx.applicationContext
        val conf = Configuration.getInstance()
        conf.load(app, app.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        conf.userAgentValue = app.packageName
        val base = File(app.cacheDir, "osmdroid")
        conf.osmdroidBasePath = base
        conf.osmdroidTileCache = File(base, "tiles")
        osmConfigured = true
    }
}

private fun LatLng.toGeo() = GeoPoint(latitude, longitude)

private fun PinKind.argb(): Int = when (this) {
    PinKind.Job -> 0xFFF25C05.toInt()
    PinKind.Worker -> 0xFF1E88E5.toInt()
    PinKind.Customer -> 0xFF2E9E4F.toInt()
}

/** Simple coloured dot with a white ring, used as the osmdroid marker icon. */
private fun pinDrawable(ctx: Context, kind: PinKind): GradientDrawable {
    val d = ctx.resources.displayMetrics.density
    return GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(kind.argb())
        setStroke((3 * d).toInt(), android.graphics.Color.WHITE)
        setSize((24 * d).toInt(), (24 * d).toInt())
    }
}

/** Mutable state kept across recompositions so the MapView and its markers are reused. */
private class OsmHolder {
    val markers = LinkedHashMap<String, Pair<PinKind, OsmMarker>>()
    var events: MapEventsOverlay? = null
    var lastFrameKey: List<String>? = null
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun OsmMap(
    pins: List<MapPin>,
    modifier: Modifier,
    approxArea: LatLng?,
    approxRadiusMeters: Double,
    line: Pair<LatLng, LatLng>?,
    onMapClick: ((LatLng) -> Unit)?,
) {
    val context = LocalContext.current
    val holder = remember { OsmHolder() }
    val clickHandler by rememberUpdatedState(onMapClick)

    val mapView = remember {
        ensureOsmConfigured(context)
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            minZoomLevel = 3.0
            maxZoomLevel = 19.0
            val start = pins.firstOrNull()?.position ?: approxArea ?: DEFAULT_CENTER
            controller.setZoom(if (pins.isEmpty() && approxArea != null) OSM_AREA_ZOOM else OSM_DEFAULT_ZOOM)
            controller.setCenter(start.toGeo())
            // Inside a verticalScroll column, keep drags on the map instead of scrolling the page.
            setOnTouchListener { v, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onResume()
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onDetach()
        }
    }

    val frameKey = pins.map { it.key } + listOfNotNull(approxArea?.toString())

    Box(modifier.clip(RoundedCornerShape(16.dp))) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.matchParentSize(),
            update = { map ->
                val ctx = map.context
                val overlays = map.overlays

                // Tap handler (kept at the bottom so markers get their taps first).
                if (onMapClick != null && holder.events == null) {
                    holder.events = MapEventsOverlay(object : MapEventsReceiver {
                        override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                            val cb = clickHandler ?: return false
                            cb(LatLng(p.latitude, p.longitude))
                            return true
                        }
                        override fun longPressHelper(p: GeoPoint): Boolean = false
                    })
                } else if (onMapClick == null) {
                    holder.events = null
                }

                // Markers: reuse by key so open info windows survive small position updates.
                val keys = pins.map { it.key }.toSet()
                holder.markers.keys.filter { it !in keys }.forEach { k ->
                    holder.markers.remove(k)?.second?.closeInfoWindow()
                }
                pins.forEach { pin ->
                    val existing = holder.markers[pin.key]
                    val marker = if (existing != null && existing.first == pin.kind) {
                        existing.second
                    } else {
                        existing?.second?.closeInfoWindow()
                        OsmMarker(map).apply {
                            icon = pinDrawable(ctx, pin.kind)
                            setAnchor(OsmMarker.ANCHOR_CENTER, OsmMarker.ANCHOR_CENTER)
                        }.also { holder.markers[pin.key] = pin.kind to it }
                    }
                    marker.position = pin.position.toGeo()
                    marker.title = pin.title
                }

                overlays.clear()
                holder.events?.let { overlays.add(it) }
                approxArea?.let { c ->
                    overlays.add(Polygon(map).apply {
                        points = Polygon.pointsAsCircle(c.toGeo(), approxRadiusMeters)
                        fillPaint.color = 0x33F25C05
                        outlinePaint.color = 0xAAF25C05.toInt()
                        outlinePaint.strokeWidth = 3f
                        setOnClickListener { _, _, _ -> false }
                        infoWindow = null
                    })
                }
                line?.let { (a, b) ->
                    overlays.add(OsmPolyline(map).apply {
                        setPoints(listOf(a.toGeo(), b.toGeo()))
                        setOnClickListener { _, _, _ -> false }
                        outlinePaint.color = 0xFFF25C05.toInt()
                        outlinePaint.strokeWidth = 10f
                        infoWindow = null
                    })
                }
                holder.markers.values.forEach { overlays.add(it.second) }

                // Re-frame only when the set of pins / approx area changes.
                if (holder.lastFrameKey != frameKey) {
                    holder.lastFrameKey = frameKey
                    val points = pins.map { it.position.toGeo() } + listOfNotNull(approxArea?.toGeo())
                    val frame = {
                        runCatching {
                            when {
                                points.size >= 2 -> map.zoomToBoundingBox(
                                    BoundingBox.fromGeoPointsSafe(points), true,
                                    (48 * ctx.resources.displayMetrics.density).toInt(), OSM_MAX_FIT_ZOOM, 600L,
                                )
                                points.size == 1 -> {
                                    map.controller.setZoom(if (approxArea != null) OSM_AREA_ZOOM else OSM_DEFAULT_ZOOM)
                                    map.controller.animateTo(points[0])
                                }
                            }
                        }
                        Unit
                    }
                    if (map.width > 0 && map.height > 0) frame()
                    else map.addOnFirstLayoutListener { _, _, _, _, _ -> frame() }
                }
                map.invalidate()
            },
        )
        Text(
            "© OpenStreetMap contributors",
            fontSize = 9.sp,
            color = Color(0xFF39433A),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .background(Color(0xB3FFFFFF), RoundedCornerShape(topStart = 6.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}
