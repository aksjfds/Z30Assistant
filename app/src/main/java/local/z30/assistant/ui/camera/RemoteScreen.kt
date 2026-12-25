package local.z30.assistant.ui.camera

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import local.z30.assistant.app.AppContainer
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.catalog.*

@Composable
fun RemoteScreen(app: AppContainer, tools: () -> Unit = {}, back: () -> Unit) {
    val vm: RemoteModel = viewModel(factory = viewModelFactory { initializer { RemoteModel(app) } })
    var leave by remember { mutableStateOf(false) }
    var dial by remember { mutableStateOf<Dial?>(null) }
    var presets by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<MediaEntry?>(null) }
    fun exit() {
        if (vm.waiting) { vm.leave(true); back() }
        else if (!vm.busy) {
            if (vm.held && vm.pending) leave = true else { vm.leave(false); back() }
        }
    }
    BackHandler { exit() }
    if (!vm.entered) {
        if (vm.pending) AlertDialog(onDismissRequest = back, title = { Text("当前文件完成后暂停传输并进入遥控？") },
            confirmButton = { TextButton({ vm.enter() }) { Text("暂停并进入") } },
            dismissButton = { TextButton(back) { Text("取消") } })
        else LaunchedEffect(vm) { vm.enter() }
    }
    if (leave) AlertDialog(onDismissRequest = { leave = false }, title = { Text("继续传输？") },
        confirmButton = { TextButton({ vm.leave(true); back() }) { Text("继续传输") } },
        dismissButton = { TextButton({ vm.leave(false); back() }) { Text("保持暂停") } })
    val device = vm.device
    val ready = device != null && !vm.busy && !vm.uncertain
    val card = device?.storage?.any { it.writable && it.free != 0L } == true
    Column(Modifier.fillMaxSize().testTag("C04").padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ exit() }, enabled = !vm.busy || vm.waiting) { Text(if (vm.waiting) "取消等候" else "返回") }
            Text("遥控拍摄", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ presets = true }, enabled = ready) { Text("预设") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (vm.waiting) Text("等待当前文件完成…")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("机身参数 · " + when (device?.backend) {
                    Backend.PtpIp -> "Wi-Fi"; Backend.UsbPtp -> "USB"; Backend.Simulated -> "模拟"; else -> "未就绪"
                }, Modifier.weight(1f))
                TextButton(vm::refresh, enabled = device != null && !vm.busy) { Text("刷新") }
            }
            Dial.entries.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (d in row) {
                        val desc = vm.descriptors[d]
                        val canWrite = desc != null && d.options(desc).isNotEmpty()
                        Surface(onClick = { dial = d }, enabled = ready && canWrite, modifier = Modifier.weight(1f)
                            .testTag("C04." + d.name), shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceVariant) {
                            Column(Modifier.padding(10.dp)) {
                                Text(d.label, style = MaterialTheme.typography.labelMedium)
                                Text(desc?.let { d.display(it.current) } ?: "—", style = MaterialTheme.typography.titleMedium)
                                Text(if (desc == null) "未提供" else if (canWrite) "调整 ›" else "当前只读",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            Text("请将机身设为单张释放模式。连拍可能生成多张照片。")
            if (!card && device != null) Text("未确认有可写存储卡，无法拍摄")
            if (vm.caps.nikon) Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(vm.autofocus, { vm.autofocus = it }, enabled = ready)
                Text("  拍摄前自动对焦")
            }
            if (device != null && !vm.caps.shutter) Text("机身未声明支持的拍摄指令")
            if (!vm.caps.focus) Text(if (vm.caps.nikon) "仅支持随快门对焦" else "机身未提供独立对焦")
            if (vm.message.isNotEmpty()) Text(vm.message, Modifier.testTag("C04.status"))
            if (vm.uncertain) Button(vm::acknowledge, enabled = !vm.busy) { Text("已检查机身，允许下次拍摄") }
            PairResolver.groups(vm.review).forEach { group ->
                val f = group.cover
                Row(Modifier.fillMaxWidth().clickable { review = f }, verticalAlignment = Alignment.CenterVertically) {
                    ShotImage(app, f, Modifier.size(88.dp))
                    Text("  ${f.name}  ›")
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(vm::focus, enabled = ready && vm.caps.focus, modifier = Modifier.widthIn(min = 64.dp)) { Text("对焦") }
            Box(Modifier.size(88.dp).border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center) {
                Button(vm::shoot, Modifier.size(68.dp).testTag("C04.shutter"),
                    enabled = ready && card && vm.caps.shutter, shape = CircleShape, contentPadding = PaddingValues(0.dp)) {
                    if (vm.busy) CircularProgressIndicator(Modifier.size(30.dp)) else Text("拍摄")
                }
            }
            TextButton(tools, enabled = ready, modifier = Modifier.widthIn(min = 64.dp)) { Text("工具") }
        }
    }
    val chosen = dial
    val photo = review
    when {
        chosen != null -> {
            val desc = vm.descriptors[chosen]
            if (ready && desc != null) key(desc) {
                ValueSheet(chosen,desc,{ dial = null }) { dial = null; vm.apply(mapOf(chosen to it)) }
            } else LaunchedEffect(Unit) { dial = null }
        }
        presets && ready -> PresetSheet(vm) { presets = false }
        photo != null && photo in vm.review -> Dialog({ review = null }, DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black).testTag("C05.review")) {
                Text("${photo.name} · ${photo.kind.label}", Modifier.padding(16.dp), color = Color.White)
                ShotImage(app,photo,Modifier.fillMaxWidth().weight(1f))
                TextButton({ review = null }) { Text("返回拍摄") }
            }
        }
    }
}

@Composable private fun ShotImage(app: AppContainer, file: MediaEntry, modifier: Modifier) {
    var retry by remember(file.key) { mutableIntStateOf(0) }
    var failed by remember(file.key) { mutableStateOf(false) }
    val bitmap by produceState<android.graphics.Bitmap?>(null, file.key, retry) {
        failed = false
        value = app.thumbs.load(file,true)
        failed = value == null
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it.asImageBitmap(),file.name,Modifier.fillMaxSize()) }
            ?: if (failed) TextButton({ retry++ }, Modifier.testTag("C05.retry")) { Text("预览不可用，重试预览") }
            else CircularProgressIndicator()
    }
}
