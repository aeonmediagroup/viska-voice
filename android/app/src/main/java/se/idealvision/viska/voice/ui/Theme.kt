package se.idealvision.viska.voice.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Viska brand palette (see the website DESIGN.md): mint on stenotype paper and ink. Fixed, no dynamic colour. */
private val ViskaLight = lightColorScheme(
    primary = Color(0xFF17A978),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7F3E7),
    onPrimaryContainer = Color(0xFF06261A),
    secondary = Color(0xFF0B6E4B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD7F3E7),
    onSecondaryContainer = Color(0xFF0B6E4B),
    tertiary = Color(0xFF3B2A8A),
    onTertiary = Color.White,
    background = Color(0xFFEEF1EE),
    onBackground = Color(0xFF1D1A2E),
    surface = Color(0xFFF8FAF8),
    onSurface = Color(0xFF1D1A2E),
    surfaceVariant = Color(0xFFE3E8E4),
    onSurfaceVariant = Color(0xFF4A4660),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAF8),
    surfaceContainer = Color(0xFFF1F4F1),
    surfaceContainerHigh = Color(0xFFE9EDEA),
    surfaceContainerHighest = Color(0xFFE3E8E4),
    outline = Color(0xFF7D8E99),
    outlineVariant = Color(0xFF9FB3BF),
    error = Color(0xFFA3242F),
    onError = Color.White,
)

private val ViskaDark = darkColorScheme(
    primary = Color(0xFF3DD9A4),
    onPrimary = Color(0xFF06261A),
    primaryContainer = Color(0xFF0B6E4B),
    onPrimaryContainer = Color(0xFFD7F3E7),
    secondary = Color(0xFF7FE3C0),
    onSecondary = Color(0xFF06261A),
    secondaryContainer = Color(0xFF0B4A34),
    onSecondaryContainer = Color(0xFFD7F3E7),
    tertiary = Color(0xFFBFB4F5),
    onTertiary = Color(0xFF261A5C),
    background = Color(0xFF15131F),
    onBackground = Color(0xFFEEF1EE),
    surface = Color(0xFF1D1A2E),
    onSurface = Color(0xFFEEF1EE),
    surfaceVariant = Color(0xFF2B2841),
    onSurfaceVariant = Color(0xFFC4C7C5),
    surfaceContainerLowest = Color(0xFF110F1A),
    surfaceContainerLow = Color(0xFF1A1729),
    surfaceContainer = Color(0xFF211E33),
    surfaceContainerHigh = Color(0xFF2B2841),
    surfaceContainerHighest = Color(0xFF35324D),
    outline = Color(0xFF7D8E99),
    outlineVariant = Color(0xFF4A4660),
    error = Color(0xFFFF8A90),
    onError = Color(0xFF3A0008),
)

@Composable
fun ViskaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) ViskaDark else ViskaLight, content = content)
}
