package local.z30.assistant.ui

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
