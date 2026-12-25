package local.z30.assistant.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import local.z30.assistant.catalog.*
import local.z30.assistant.transfer.*
import local.z30.assistant.ui.album.Tile
import local.z30.assistant.ui.theme.CameraTheme
import local.z30.assistant.ui.transfer.TaskRow

private val photo = MediaEntry("jpeg","preview",null,1,1,"DCIM","DSC_0123.JPG","20250101",
    Kind.JPEG,22900000,640,424,false,null,0x3801)

@Preview(widthDp = 160)
@Composable private fun SelectedPair() {
    CameraTheme {
        Tile(null, Group(listOf(photo, photo.copy(key = "nef", kind = Kind.NEF))), false, 2, true, 1, {}, {})
    }
}

@Composable private fun TransferPreview(phase: Phase) {
    val t = TransferTask.create("preview",0,photo,DEFAULT_FOLDER,false)
        .next(phase, if (phase == Phase.WaitingPermission) "目录已失效，请重新授权" else "")
    CameraTheme { Surface { Box(Modifier.padding(16.dp)) { TaskRow(t,14200000) {} } } }
}
@Preview(widthDp = 390)
@Composable private fun Copying() = TransferPreview(Phase.Copying)

@Preview(widthDp = 320, fontScale = 1.5f)
@Composable private fun DirectoryUnavailable() = TransferPreview(Phase.WaitingPermission)
