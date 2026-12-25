package local.z30.assistant.ui.shoot

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.*
import local.z30.assistant.app.AppContainer
import local.z30.assistant.shoot.*
import local.z30.assistant.ui.transfer.Location

@Composable
internal fun LocalScreen(app: AppContainer,tool: Tool,leave: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val vm: LocalModel = viewModel(key = tool.name,factory = viewModelFactory {
        initializer { LocalModel(app,tool,context.contentResolver,context.cacheDir) }
    })
    val stage = vm.stage
    Foreground(stage == Stage.Run,vm::stop)
    var confirm by remember { mutableStateOf(false) }
    fun back() {
        when (stage) {
            Stage.Pick -> leave()
            Stage.Review -> vm.stage = Stage.Pick
            Stage.Run -> if (!vm.publishing) confirm = true
            Stage.Result -> if (vm.success) { vm.clear(); leave() } else vm.review()
        }
    }
    BackHandler { back() }
    LaunchedEffect(stage) { if (stage != Stage.Run) confirm = false }
    if (confirm && stage == Stage.Run && !vm.publishing) AlertDialog(
        onDismissRequest = { confirm = false },title = { Text("离开将停止本次合成") },
        confirmButton = { TextButton({ confirm = false; vm.stop("已取消") }) { Text("停止合成") } },
        dismissButton = { TextButton({ confirm = false }) { Text("继续合成") } })
    Column(Modifier.fillMaxSize().testTag("S04").padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ back() },enabled = !vm.publishing) { Text("返回") }
            Text("${tool.title} · ${stage.ordinal+1}/4 ${stage.label}",style = MaterialTheme.typography.titleLarge)
        }
        when (stage) {
            Stage.Pick -> Pick(vm)
            Stage.Review -> Review(vm)
            Stage.Run -> {
                Text(if (vm.publishing) "正在保存并校验" else "当前帧 ${vm.frame} / ${vm.photos.size}")
                LinearProgressIndicator(progress = { vm.frame.toFloat()/vm.photos.size }, modifier = Modifier.fillMaxWidth())
                Text("请保持本页在前台")
                if (!vm.publishing) Button({ vm.stop("已取消") }) { Text("取消合成") }
            }
            Stage.Result -> {
                Text(vm.result,Modifier.weight(1f).verticalScroll(rememberScrollState()))
                Button({ back() },Modifier.fillMaxWidth()) { Text(if (vm.success) "完成" else "回到核对") }
            }
        }
    }
}

@Composable private fun ColumnScope.Pick(vm: LocalModel) {
    var show by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val clip = data.clipData
            val uris = if (clip == null) listOfNotNull(data.data)
                else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
            if (data.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0)
                uris.forEach { runCatching { vm.resolver.takePersistableUriPermission(it,Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            vm.add(uris)
        }
    }
    if (show) {
        val records by produceState<List<Pair<String,String>>?>(null) { value = vm.downloads() }
        val chosen = remember { mutableStateListOf<String>() }
        AlertDialog(onDismissRequest = { show = false },title = { Text("从已下载照片选择") },
            text = {
                if (records == null) Text("正在核对下载记录")
                else if (records.isNullOrEmpty()) Text("没有可用的已下载 JPEG")
                else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(records.orEmpty()) { (uri,name) ->
                        TextButton({ if (!chosen.remove(uri)) chosen.add(uri) }) {
                            Text((if (uri in chosen) "✓ " else "")+name)
                        }
                    }
                }
            },confirmButton = { TextButton({ show = false; vm.add(chosen.map { Uri.parse(it) }) },
                enabled = chosen.isNotEmpty()) { Text("加入选片") } })
    }
    LazyColumn(Modifier.weight(1f)) {
        item {
            Text("使用本地 JPEG · 至少两张不同照片")
            TextButton({ show = true },enabled = !vm.busy) { Text("从已下载照片选择") }
            TextButton({
                runCatching { picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }) }.onFailure { vm.problems = listOf("系统文件选择器不可用") }
            },enabled = !vm.busy) { Text("选择本地 JPEG") }
            if (vm.busy) LinearProgressIndicator()
        }
        items(vm.problems) { Text(it,color = MaterialTheme.colorScheme.error) }
        itemsIndexed(vm.photos) { i,p ->
            TextButton({ vm.index = i; vm.remove() },enabled = !vm.busy) { Text("${i+1} · ${p.name} · 移除") }
        }
    }
    Button({ vm.review() },Modifier.fillMaxWidth(),enabled = !vm.busy && vm.photos.size >= 2) {
        Text("核对已选 ${vm.photos.size} 张")
    }
}

@Composable private fun Picture(vm: LocalModel,p: Photo,edge: Int,modifier: Modifier) {
    key(p.uri,edge) {
        val bitmap by produceState<Bitmap?>(null) {
            value = withContext(Dispatchers.IO) { runCatching { vm.resolver.preview(p,edge) }.getOrNull() }
        }
        bitmap?.let { Image(it.asImageBitmap(),p.name,modifier) } ?: Box(modifier) { Text("预览…") }
    }
}

@Composable private fun ColumnScope.Review(vm: LocalModel) {
    var folder by remember { mutableStateOf(false) }
    if (folder) Location(vm.app.transfers.storage,pick = { vm.folder = it; folder = false }) { folder = false }
    val first = vm.photos.first()
    val current = vm.photos[vm.index]
    val errors = if (vm.movie) emptyList() else vm.photos.filter {
        it.size != first.size || it.orientation != first.orientation
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Picture(vm,current,960,Modifier.fillMaxWidth().height(210.dp))
        Text("${vm.index+1} / ${vm.photos.size} · ${current.name}")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(vm.photos,key = { _,p -> p.uri }) { i,p ->
                Column(Modifier.clickable { vm.index = i }) {
                    Picture(vm,p,144,Modifier.size(68.dp))
                    Text(if (i == vm.index) "✓ ${i+1}" else "${i+1}")
                }
            }
        }
        TextButton(vm::remove,enabled = !vm.busy) { Text("移除当前照片") }
        Text("按拍摄时间、文件名排序 · ${vm.photos.count { it.taken == null }} 张时间未知，排在末尾")
        if (vm.movie) Text("无声 MP4 · 10 fps · 预计 ${vm.photos.size/10.0} 秒 · 目标 1080p")
        else Text("要求相同机位、尺寸和方向 · JPEG 95")
        errors.forEach { Text("${it.name} · 尺寸或方向不一致",color = MaterialTheme.colorScheme.error) }
        if (vm.busy) LinearProgressIndicator()
        else if (vm.choices.isEmpty()) Text(if (vm.movie) "无支持 1080p 或 720p 的 AVC 编码器" else "剩余内存不足")
        else {
            Text("输出尺寸 · ${vm.size ?: "内存不足，请选择较小尺寸"}")
            vm.choices.forEach { size -> TextButton({ vm.size = size }) { Text(size.toString()) } }
        }
        TextButton({ folder = true }) { Text("保存位置 · ${vm.folder.ifBlank { "请选择目录" }}") }
    }
    Button(vm::start,Modifier.fillMaxWidth(),enabled = vm.size != null && errors.isEmpty() &&
        !vm.busy && vm.folder.isNotBlank()) { Text(vm.tool.action) }
}
