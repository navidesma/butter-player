package ir.navid.butterplayer

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource

private val ButterPlayerColorScheme = darkColorScheme(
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
    onBackground = Color(0xFFE2F2EE),
    surface = Color(0xFF132321),
    onSurface = Color(0xFFE2F2EE),
    surfaceVariant = Color(0xFF1C302D),
    surfaceContainerLow = Color(0xFF101D1B),
    surfaceContainer = Color(0xFF132321),
    surfaceContainerHigh = Color(0xFF1C302D),
    surfaceContainerHighest = Color(0xFF253B37),
    onSurfaceVariant = Color(0xFFBDD4CE),
    outline = Color(0xFF859D97),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color.Black,
)

@Composable
fun ButterPlayerTheme(content: @Composable () -> Unit) {
    val background = colorResource(R.color.app_background)
    val colorScheme = remember(background) {
        ButterPlayerColorScheme.copy(background = background, surfaceContainerLowest = background)
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
