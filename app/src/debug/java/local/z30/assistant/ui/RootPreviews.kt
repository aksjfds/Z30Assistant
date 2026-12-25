package local.z30.assistant.ui

import java.util.UUID
import local.z30.assistant.camera.model.Backend
import local.z30.assistant.camera.model.Store
import local.z30.assistant.camera.readCaps
import local.z30.assistant.ui.camera.ConnectedScreen
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import local.z30.assistant.ui.album.AlbumScreen
import local.z30.assistant.ui.camera.CameraScreen
import local.z30.assistant.ui.theme.CameraTheme

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun DisconnectedPreview() {
    CameraTheme { Surface { CameraScreen(false, {}, {}) } }
}

@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun EmptyAlbumPreview() {
    CameraTheme { Surface { AlbumScreen {} } }
}

@Composable
private fun DevicePreview(withCard: Boolean) {
    val epoch = UUID(0, 0)
    val stores = if (withCard) listOf(Store(epoch, 1u, 64000000000L, 32000000000L)) else emptyList()
    val caps = readCaps(epoch, Backend.Simulated, "1.0", null, stores, setOf(0x1007, 0x1008, 0x1009, 0x100A), 75)
    CameraTheme { Surface { ConnectedScreen(caps) {} } }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun ConnectedPreview() = DevicePreview(true)

@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun NoCardPreview() = DevicePreview(false)
