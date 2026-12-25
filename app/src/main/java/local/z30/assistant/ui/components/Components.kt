package local.z30.assistant.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import local.z30.assistant.ui.theme.Dimensions

@Composable
fun PageScaffold(
    tag: String,
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize().testTag(tag)) {
        val edge = if (maxWidth < 360.dp) 12.dp else Dimensions.edge
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = edge, vertical = Dimensions.gap),
            verticalArrangement = Arrangement.spacedBy(Dimensions.section)
        ) {
            Text(
                title, Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

@Composable
fun StatePanel(icon: ImageVector, title: String, detail: String, action: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimensions.gap)
    ) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
        Text(detail, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action()
    }
}

@Composable
fun PrimaryAction(label: String, tag: String, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = Modifier.heightIn(min = Dimensions.action).testTag(tag),
        shape = RoundedCornerShape(14.dp)
    ) { Text(label, style = MaterialTheme.typography.bodyLarge) }
}

@Composable
fun SettingRow(icon: ImageVector, label: String, hint: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(Dimensions.radius)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(Dimensions.edge),
            horizontalArrangement = Arrangement.spacedBy(Dimensions.edge),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleMedium)
                Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", style = MaterialTheme.typography.titleLarge)
        }
    }
}
