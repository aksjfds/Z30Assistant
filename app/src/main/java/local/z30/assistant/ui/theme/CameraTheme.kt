package local.z30.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val colors = darkColorScheme(
    primary = Color(0xFFFFD451),
    onPrimary = Color(0xFF19160D),
    background = Color(0xFF101114),
    onBackground = Color(0xFFF4F5F7),
    surface = Color(0xFF1A1C20),
    onSurface = Color(0xFFF4F5F7)
)

@Composable
fun CameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
