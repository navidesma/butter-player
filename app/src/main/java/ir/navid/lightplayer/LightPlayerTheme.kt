package ir.navid.lightplayer

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightPlayerColorScheme = darkColorScheme(
    // A lighter teal keeps primary text readable on dark surfaces.
    primary = Color(0xFF3CC0A9),
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF064B43),
    onPrimaryContainer = Color(0xFFD6FFF6),
    secondary = Color(0xFF8ED8C8),
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF0E453B),
    onSecondaryContainer = Color(0xFFB8F5E5),
    tertiary = Color(0xFFA4D7FF),
    onTertiary = Color(0xFF00344F),
    tertiaryContainer = Color(0xFF084763),
    onTertiaryContainer = Color(0xFFCBE8FF),
    background = Color(0xFF061A17),
    onBackground = Color(0xFFE2F2EE),
    surface = Color(0xFF0A2420),
    onSurface = Color(0xFFE2F2EE),
    surfaceVariant = Color(0xFF1B3933),
    onSurfaceVariant = Color(0xFFBDD4CE),
    outline = Color(0xFF859D97),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color.Black,
)

@Composable
fun LightPlayerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightPlayerColorScheme,
        content = content,
    )
}
