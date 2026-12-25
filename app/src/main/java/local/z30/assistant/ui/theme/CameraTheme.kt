package local.z30.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object Dimensions {
    val edge = 16.dp
    val section = 24.dp
    val gap = 12.dp
    val toolbar = 56.dp
    val navigation = 72.dp
    val action = 52.dp
    val radius = 16.dp
}

private val colors = darkColorScheme(
    primary = Color(0xFFFFD451),
    onPrimary = Color(0xFF19160D),
    secondary = Color(0xFFB9BFC9),
    primaryContainer = Color(0xFF393420),
    onPrimaryContainer = Color(0xFFFFD451),
    background = Color(0xFF101114),
    onBackground = Color(0xFFF4F5F7),
    surface = Color(0xFF1A1C20),
    onSurface = Color(0xFFF4F5F7),
    surfaceVariant = Color(0xFF25282E),
    onSurfaceVariant = Color(0xFFB9BFC9),
    outline = Color(0xFF858B95),
    outlineVariant = Color(0xFF34373D),
    error = Color(0xFFFF8D91),
    onError = Color(0xFF30090B)
)

@Composable
fun CameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
