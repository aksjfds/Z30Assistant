package local.z30.assistant.ui.transfer

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import local.z30.assistant.R
import local.z30.assistant.ui.components.*

@Composable
fun TransferScreen(onContinue: () -> Unit) {
    PageScaffold("T01", stringResource(R.string.transfer)) {
        StatePanel(
            ImageVector.vectorResource(R.drawable.ic_transfer),
            stringResource(R.string.transfer_title),
            stringResource(R.string.transfer_hint)
        ) {
            PrimaryAction(stringResource(R.string.go_album), "T01.continue", onContinue)
        }
    }
}
