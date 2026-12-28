package app.shruticall.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Polished rosewood, brass and ivory, as on a tanpura.
private val Light = lightColorScheme(
    primary = Color(0xFF6A2A3B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF3DDE2),
    onPrimaryContainer = Color(0xFF3D0F1C),
    secondary = Color(0xFF8A6116),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF3DDE2),
    onSecondaryContainer = Color(0xFF3D0F1C),
    tertiary = Color(0xFF256E52),
    onTertiary = Color.White,
    background = Color(0xFFF5F3F7),
    onBackground = Color(0xFF221B25),
    surface = Color.White,
    surfaceContainer = Color.White,
    onSurface = Color(0xFF221B25),
    surfaceVariant = Color(0xFFE9E4EC),
    onSurfaceVariant = Color(0xFF5B5161),
    outline = Color(0xFFB9AFBF),
    outlineVariant = Color(0xFFDDD6E1),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFE9A9B8),
    onPrimary = Color(0xFF45101F),
    primaryContainer = Color(0xFF55202F),
    onPrimaryContainer = Color(0xFFF9DDE3),
    secondary = Color(0xFFE0B566),
    onSecondary = Color(0xFF3D2A00),
    secondaryContainer = Color(0xFF55202F),
    onSecondaryContainer = Color(0xFFF9DDE3),
    tertiary = Color(0xFF7CC9A7),
    onTertiary = Color(0xFF00382A),
    background = Color(0xFF17121B),
    onBackground = Color(0xFFEFE9F2),
    surface = Color(0xFF221B27),
    surfaceContainer = Color(0xFF221B27),
    onSurface = Color(0xFFEFE9F2),
    surfaceVariant = Color(0xFF352C3B),
    onSurfaceVariant = Color(0xFFC6BBCC),
    outline = Color(0xFF7C7083),
    outlineVariant = Color(0xFF43394A),
    error = Color(0xFFF2B8B5),
)

/** The call screen is always dark, like a stage. */
object Stage {
    val Background = Color(0xFF17121B)
    val Card = Color(0xE62A2230)
    val Text = Color(0xFFF5F0F7)
    val Quiet = Color(0xFFBDB1C4)
    val Button = Color(0xFF3B3142)
    val Brass = Color(0xFFE0B566)
    val Leave = Color(0xFFC6362F)
}

@Composable
fun ShrutiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
