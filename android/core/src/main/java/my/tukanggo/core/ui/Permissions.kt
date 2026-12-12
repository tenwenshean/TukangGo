package my.tukanggo.core.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import my.tukanggo.core.util.LOCATION_PERMISSIONS
import my.tukanggo.core.util.Locations
import my.tukanggo.core.util.Notifier

/** Asks once for notification (Android 13+) and location permission when the main screen opens. */
@Composable
fun AskStartupPermissions(onLocationResult: (Boolean) -> Unit = {}) {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onLocationResult(Locations.hasPermission(ctx))
    }
    LaunchedEffect(Unit) {
        val wanted = buildList {
            if (!Locations.hasPermission(ctx)) addAll(LOCATION_PERMISSIONS)
            if (Build.VERSION.SDK_INT >= 33 && !Notifier.canPost(ctx)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (wanted.isNotEmpty()) launcher.launch(wanted.toTypedArray()) else onLocationResult(true)
    }
}
