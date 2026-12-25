package local.z30.assistant.ui.camera

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.*
import kotlin.math.roundToInt
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*

@Composable
internal fun ValueSheet(dial: Dial, desc: PropertyDescriptor, close: () -> Unit, apply: (CameraValue) -> Unit) {
    val options = remember(desc) { dial.options(desc) }
    if (options.isEmpty()) { LaunchedEffect(Unit) { close() }; return }
    var index by remember { mutableIntStateOf(options.indexOf(desc.current).coerceAtLeast(0)) }
    val draft = options[index]
    AlertDialog(onDismissRequest = close, modifier = Modifier.testTag("C05.value"),
        title = { Text("${dial.label} · 当前 ${dial.display(desc.current)}") }, text = {
            Column {
                if (dial == Dial.ISO) Text("仅调整机身报告的感光度，不切换自动 ISO。")
                if (desc.range != null && options.size > 1) {
                    Text(dial.display(draft),style = MaterialTheme.typography.headlineMedium)
                    Slider(index.toFloat(), { index = it.roundToInt().coerceIn(options.indices) },
                        valueRange = 0f..options.lastIndex.toFloat(), modifier = Modifier.testTag("C05.slider").semantics {
                            contentDescription = dial.label
                            stateDescription = dial.display(draft)
                        })
                    Row {
                        TextButton({ index-- }, enabled = index > 0) { Text("−") }
                        TextButton({ index++ }, enabled = index < options.lastIndex) { Text("＋") }
                    }
                } else LazyColumn(Modifier.heightIn(max = 320.dp), state = rememberLazyListState(index)) {
                    itemsIndexed(options) { i, value ->
                        Row(Modifier.fillMaxWidth().clickable { index = i }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(index == i, { index = i })
                            Text(dial.display(value))
                        }
                    }
                }
            }
        }, confirmButton = {
            TextButton({ apply(draft) }, Modifier.testTag("C05.apply"), enabled = draft != desc.current) { Text("应用") }
        }, dismissButton = { TextButton(close) { Text("取消") } })
}

@Composable
internal fun PresetSheet(vm: RemoteModel, close: () -> Unit) {
    val context = LocalContext.current
    val store = remember { CameraPresets(context.applicationContext) }
    val saved = remember { store.read() }
    val available = vm.descriptors.filter { (d,v) -> d.known(v.current) }
    var name by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(available.keys.toSet()) }
    var creating by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    var overwrite by remember { mutableStateOf(false) }
    val targets = preview?.let { saved[it] }.orEmpty()
    val valid = targets.filter { (d,v) -> d.accepts(vm.descriptors[d],v) }
    val chosen = available.filterKeys { it in selected }.mapValues { it.value.current }
    AlertDialog(onDismissRequest = close, modifier = Modifier.testTag("C05.presets"),
        title = { Text(preview ?: "拍摄预设") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    creating -> {
                        OutlinedTextField(name, { name = it.take(32); overwrite = false }, singleLine = true,
                            label = { Text("名称（1–32 字符）") })
                        if (name.trim() in saved) Text("已有同名预设，请更名或确认覆盖")
                        available.forEach { (d,p) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(d in selected, { selected = if (it) selected + d else selected - d })
                                Text(d.label + " · " + d.display(p.current))
                            }
                        }
                    }
                    preview != null -> Dial.entries.forEach { d ->
                        targets[d]?.let { v ->
                            val current = vm.descriptors[d]?.let { d.display(it.current) } ?: "—"
                            Text("${d.label}  $current → ${d.display(v)}" + if (d in valid) "" else " · 跳过")
                        }
                    }
                    else -> {
                        TextButton({ creating = true }, enabled = available.isNotEmpty()) { Text("保存当前参数") }
                        saved.keys.sorted().forEach { key -> TextButton({ preview = key }) { Text(key) } }
                    }
                }
            }
        }, confirmButton = {
            if (creating) TextButton({
                if (name.trim() in saved && !overwrite) overwrite = true
                else { store.save(name, chosen); close() }
            }, enabled = name.isNotBlank() && chosen.isNotEmpty()) { Text(if (overwrite) "确认覆盖" else "保存") }
            else if (preview != null) TextButton({ close(); vm.apply(valid, targets.keys - valid.keys) }, enabled = valid.isNotEmpty()) {
                Text("应用可用项")
            }
        }, dismissButton = { TextButton(close) { Text("返回拍摄") } })
}
