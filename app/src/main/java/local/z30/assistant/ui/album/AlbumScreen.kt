package local.z30.assistant.ui.album

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import local.z30.assistant.R
import local.z30.assistant.ui.components.*

@Composable
fun AlbumScreen(onContinue: () -> Unit) {
    PageScaffold("A01", stringResource(R.string.album)) {
        StatePanel(
            ImageVector.vectorResource(R.drawable.ic_album),
            stringResource(R.string.album_title),
            stringResource(R.string.album_hint)
        ) {
            PrimaryAction(stringResource(R.string.go_camera), "A01.continue", onContinue)
        }
    }
}
