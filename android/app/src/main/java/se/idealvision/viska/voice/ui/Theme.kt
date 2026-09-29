package se.idealvision.viska.voice.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val ViskaLight = lightColorScheme(primary = Color(0xFF3949AB), secondary = Color(0xFF00897B))
private val ViskaDark = darkColorScheme(primary = Color(0xFF9FA8DA), secondary = Color(0xFF4DB6AC))

@Composable
fun ViskaTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> ViskaDark
        else -> ViskaLight
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
