package uz.jarvis.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * JARVIS looks modern and calm rather than loud (README §37).
 *
 * Dark is the default because the assistant is mostly used by voice, often with
 * the screen glanced at rather than read.
 */
object JarvisColors {
    val Cyan = Color(0xFF3BE8F5)
    val CyanDim = Color(0xFF1B7F8C)
    val Deep = Color(0xFF05070D)
    val Surface = Color(0xFF0D121C)
    val SurfaceVariant = Color(0xFF161E2C)
    val Amber = Color(0xFFFFC46B)
    val Danger = Color(0xFFFF6B6B)
    val Success = Color(0xFF5BE49B)
    val OnDark = Color(0xFFE6EDF7)
    val OnDarkMuted = Color(0xFF93A2B8)
}

private val DarkScheme = darkColorScheme(
    primary = JarvisColors.Cyan,
    onPrimary = JarvisColors.Deep,
    secondary = JarvisColors.CyanDim,
    background = JarvisColors.Deep,
    onBackground = JarvisColors.OnDark,
    surface = JarvisColors.Surface,
    onSurface = JarvisColors.OnDark,
    surfaceVariant = JarvisColors.SurfaceVariant,
    onSurfaceVariant = JarvisColors.OnDarkMuted,
    error = JarvisColors.Danger,
    tertiary = JarvisColors.Amber,
)

private val LightScheme = lightColorScheme(
    primary = JarvisColors.CyanDim,
    secondary = JarvisColors.Cyan,
    error = JarvisColors.Danger,
    tertiary = Color(0xFF9A6B18),
)

private val JarvisTypography = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Light, letterSpacing = 1.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Normal, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp),
)

@Composable
fun JarvisTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = JarvisTypography,
        content = content,
    )
}
