package local.z30.assistant.ui.camera

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import local.z30.assistant.R
import local.z30.assistant.camera.SessionState
import local.z30.assistant.camera.model.Backend
import local.z30.assistant.ui.components.*
import local.z30.assistant.ui.theme.Dimensions

enum class Guide(val title: Int, val icon: Int, val hint: Int, val steps: Int) {
    Usb(R.string.usb, R.drawable.ic_usb, R.string.usb_hint, R.string.usb_steps),
    Wifi(R.string.wifi, R.drawable.ic_wifi, R.string.wifi_hint, R.string.wifi_steps)
}

@Composable
fun CameraScreen(
    mock: Boolean, onGuide: (Guide) -> Unit, onConnect: () -> Unit,
    session: SessionState = SessionState.Idle, last: Backend? = null, onDisconnect: () -> Unit = {}, onBrowse: () -> Unit = {}, onRemote: () -> Unit = {}, summary: String = "", onTools: () -> Unit = {}
) {
    if (session is SessionState.Ready) {
        ConnectedScreen(session.device, onBrowse, onRemote, summary, onTools, onDisconnect)
        return
    }
    PageScaffold("C01", stringResource(R.string.camera)) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Dimensions.gap)
        ) {
            Icon(
                ImageVector.vectorResource(R.drawable.ic_camera), null,
                Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary
            )
            Text(stringResource(R.string.connect_title), style = MaterialTheme.typography.titleLarge)
            androidx.compose.material3.TextButton(onTools) { Text("高级拍摄") }
            ConnectionStatus(session, onDisconnect)
            if (session is SessionState.Retrying || session is SessionState.Opening) return@Column
            if (mock) {
                Text(stringResource(R.string.mock_info))
                PrimaryAction(stringResource(R.string.mock_connect), "C01.mock", onConnect)
            } else {
                Text(stringResource(R.string.choose_method), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Guide.entries.forEach { guide ->
                    SettingRow(
                        ImageVector.vectorResource(guide.icon),
                        stringResource(guide.title), stringResource(guide.hint)
                    ) { onGuide(guide) }
                }
                if (last != null) Text("上次使用 " + if (last == Backend.PtpIp) "Wi-Fi" else "USB")
            }
        }
    }
}
