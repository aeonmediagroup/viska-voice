package se.idealvision.viska.voice.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Viska brand signal orange, the same in light and dark. Used for large, non-text marks (record
 * button, level meter) where 3:1 is enough; text and filled buttons use the deeper tone from the scheme.
 */
val ViskaSignal = Color(0xFFFA4B16)

/** Warm off-white on [ViskaSignal], the colour of the bars in the app icon. */
val ViskaOnSignal = Color(0xFFFFFAF0)

/** Viska "Anslag" palette, orange variant (see website design-proposals): signal orange on warm paper and ink. Fixed, no dynamic colour. */
private val ViskaLight = lightColorScheme(
    primary = Color(0xFFBC3307),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFF0E7),
    onPrimaryContainer = Color(0xFF7A2105),
    secondary = Color(0xFF62625C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFF0E7),
    onSecondaryContainer = Color(0xFFBC3307),
    tertiary = Color(0xFF5951A2),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEFECFA),
    onTertiaryContainer = Color(0xFF2E2860),
    background = Color(0xFFF8F6F0),
    onBackground = Color(0xFF21211E),
    surface = Color(0xFFFFFEFA),
    onSurface = Color(0xFF21211E),
    surfaceVariant = Color(0xFFEEECE5),
    onSurfaceVariant = Color(0xFF62625C),
    surfaceTint = Color(0xFFBC3307),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFEFA),
    surfaceContainer = Color(0xFFF4F2EB),
    surfaceContainerHigh = Color(0xFFEEECE5),
    surfaceContainerHighest = Color(0xFFE8E6DE),
    outline = Color(0xFF77776F),
    outlineVariant = Color(0xFFDEDDD5),
    error = Color(0xFFB3112B),
    onError = Color.White,
    errorContainer = Color(0xFFFFDADD),
    onErrorContainer = Color(0xFF5C0012),
)

private val ViskaDark = darkColorScheme(
    primary = Color(0xFFFF946A),
    onPrimary = Color(0xFF3A1304),
    primaryContainer = Color(0xFF4D2E23),
    onPrimaryContainer = Color(0xFFFFD9C8),
    secondary = Color(0xFFC0C1B9),
    onSecondary = Color(0xFF21211E),
    secondaryContainer = Color(0xFF4D2E23),
    onSecondaryContainer = Color(0xFFFF946A),
    tertiary = Color(0xFFC3B4FF),
    onTertiary = Color(0xFF2E2860),
    tertiaryContainer = Color(0xFF3B374D),
    onTertiaryContainer = Color(0xFFE4DCFF),
    background = Color(0xFF1E1F1D),
    onBackground = Color(0xFFF7F6EF),
    surface = Color(0xFF292A27),
    onSurface = Color(0xFFF7F6EF),
    surfaceVariant = Color(0xFF333430),
    onSurfaceVariant = Color(0xFFC0C1B9),
    surfaceTint = Color(0xFFFF946A),
    surfaceContainerLowest = Color(0xFF181917),
    surfaceContainerLow = Color(0xFF232421),
    surfaceContainer = Color(0xFF2E2F2B),
    surfaceContainerHigh = Color(0xFF383934),
    surfaceContainerHighest = Color(0xFF444540),
    outline = Color(0xFFADADA6),
    outlineVariant = Color(0xFF41423D),
    error = Color(0xFFFF8A9A),
    onError = Color(0xFF4A0010),
    errorContainer = Color(0xFF6B1423),
    onErrorContainer = Color(0xFFFFDADD),
)

@Composable
fun ViskaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) ViskaDark else ViskaLight, content = content)
}
