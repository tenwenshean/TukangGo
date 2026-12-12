package my.tukanggo.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Orange = Color(0xFFF25C05)
val OrangeSoft = Color(0xFFFFF0E6)
val Graphite = Color(0xFF17191C)
val Ok = Color(0xFF1D7A46)
val OkSoft = Color(0xFFE5F5EC)
val Gold = Color(0xFF8A5A00)
val GoldSoft = Color(0xFFFDF3D8)
val StarYellow = Color(0xFFF5A400)

private val Light = lightColorScheme(
    primary = Orange,
    onPrimary = Color.White,
    primaryContainer = OrangeSoft,
    onPrimaryContainer = Color(0xFF5A2000),
    secondary = Graphite,
    onSecondary = Color.White,
    tertiary = Ok,
    background = Color(0xFFF6F7F9),
    surface = Color.White,
    surfaceVariant = Color(0xFFEDEFF2),
    onSurface = Graphite,
    onSurfaceVariant = Color(0xFF5D646D),
    outline = Color(0xFFD9DDE2),
    error = Color(0xFFB42318),
)

private val Dark = darkColorScheme(
    primary = Orange,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3A2112),
    onPrimaryContainer = Color(0xFFFFDBC8),
    secondary = Color(0xFFEEF0F2),
    onSecondary = Graphite,
    tertiary = Color(0xFF4CC785),
    background = Color(0xFF121417),
    surface = Color(0xFF1B1E23),
    surfaceVariant = Color(0xFF22262C),
    onSurface = Color(0xFFEEF0F2),
    onSurfaceVariant = Color(0xFF9AA3AD),
    outline = Color(0xFF2C3138),
    error = Color(0xFFFF8A80),
)

@Composable
fun TukangTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
