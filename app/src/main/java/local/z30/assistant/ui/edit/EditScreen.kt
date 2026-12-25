package local.z30.assistant.ui.edit

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import local.z30.assistant.R
import local.z30.assistant.ui.components.*

@Composable
fun EditScreen() {
    PageScaffold("E01", stringResource(R.string.edit)) {
        StatePanel(
            ImageVector.vectorResource(R.drawable.ic_edit),
            stringResource(R.string.edit_title),
            stringResource(R.string.edit_hint)
        )
    }
}
