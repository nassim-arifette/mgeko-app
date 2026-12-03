package app.mgeko.reader.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Pink = Color(0xFFFF4D8D)
private val Purple = Color(0xFF8B5CF6)

private val Dark = darkColorScheme(
    primary = Pink, onPrimary = Color.White, secondary = Purple, onSecondary = Color.White,
    background = Color(0xFF0E0F13), onBackground = Color(0xFFECEDF2),
    surface = Color(0xFF0E0F13), onSurface = Color(0xFFECEDF2),
    surfaceVariant = Color(0xFF1B1D24), onSurfaceVariant = Color(0xFF9CA0AD),
    surfaceContainer = Color(0xFF16181E), surfaceContainerHigh = Color(0xFF1B1D24), surfaceContainerHighest = Color(0xFF23262F),
    outline = Color(0xFF3A3E4A), outlineVariant = Color(0xFF262932),
    primaryContainer = Color(0xFF4A1830), onPrimaryContainer = Color(0xFFFFD9E4),
    secondaryContainer = Color(0xFF2B2440), onSecondaryContainer = Color(0xFFE4DBFF),
)

private val Light = lightColorScheme(
    primary = Color(0xFFE0356F), onPrimary = Color.White, secondary = Color(0xFF7C4DE8), onSecondary = Color.White,
    background = Color(0xFFF7F7FA), onBackground = Color(0xFF16181E),
    surface = Color(0xFFF7F7FA), onSurface = Color(0xFF16181E),
    surfaceVariant = Color(0xFFECEDF2), onSurfaceVariant = Color(0xFF5E6270),
    surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFF0F0F5), surfaceContainerHighest = Color(0xFFE6E7ED),
    outline = Color(0xFFC3C6D0), outlineVariant = Color(0xFFE1E2E9),
    primaryContainer = Color(0xFFFFD9E4), onPrimaryContainer = Color(0xFF5C0F2C),
    secondaryContainer = Color(0xFFE9E0FF), onSecondaryContainer = Color(0xFF2B1466),
)

@Composable
fun MgekoTheme(theme: String, content: @Composable () -> Unit) {
    val dark = when (theme) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
