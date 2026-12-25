package local.z30.assistant.ui.album

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import local.z30.assistant.R
import local.z30.assistant.ui.components.*

@Composable
fun AlbumScreen(connected: Boolean = false, onContinue: () -> Unit) {
    PageScaffold("A01", stringResource(R.string.album)) {
        StatePanel(
            ImageVector.vectorResource(R.drawable.ic_album),
            if (connected) "相机已连接" else stringResource(R.string.album_title),
            if (connected) "相册浏览尚未接入。" else stringResource(R.string.album_hint)
        ) {
            if (!connected) PrimaryAction(stringResource(R.string.go_camera), "A01.continue", onContinue)
        }
    }
}
