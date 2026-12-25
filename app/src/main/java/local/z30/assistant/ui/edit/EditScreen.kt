package local.z30.assistant.ui.edit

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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import local.z30.assistant.R
import local.z30.assistant.catalog.Kind
import local.z30.assistant.edit.*
import local.z30.assistant.transfer.*

@Composable internal fun picker(vm: EditModel,receive: (List<Pick>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val clip = data.clipData
            val uris = if (clip != null) (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                else listOfNotNull(data.data)
            receive(uris.map { uri ->
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                val durable = (data.flags and flags) == flags && runCatching {
                    vm.resolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }.isSuccess
                Pick(uri,temporary = !durable)
            })
        }
    }
    return {
        runCatching {
            launcher.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            })
        }.onFailure { vm.message = "文件选择器不可用" }
    }
}

@Composable internal fun Thumb(vm: EditModel,s: Source,modifier: Modifier,r: EditRecipe? = null) {
    val bmp by produceState<Bitmap?>(null,s,r) {
        try {
            val source = vm.thumb(s)
            value = if (r == null) source else vm.preview(source,r).second
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { value = null }
    }
    bmp?.let { Image(it.asImageBitmap(),s.name,modifier) } ?: Box(modifier) { Text("预览") }
}

@Composable internal fun Notices(vm: EditModel) {
    if (vm.busy || vm.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (vm.message.isNotBlank()) Text(vm.message,color = MaterialTheme.colorScheme.error)
    vm.errors.forEach { Text(it,color = MaterialTheme.colorScheme.error) }
}

@Composable fun EditScreen(vm: EditModel,session: () -> Unit,export: () -> Unit,back: (() -> Unit)? = null) {
    val tasks by vm.app.transfers.tasks.collectAsStateWithLifecycle()
    val available by produceState<List<TransferTask>>(emptyList(),tasks) {
        value = withContext(Dispatchers.IO) {
            tasks.asReversed().filter { t ->
                ensureActive()
                !t.source.key.startsWith("local:") && t.phase in setOf(Phase.Done,Phase.Skipped) && t.source.kind != Kind.VIDEO &&
                    t.uri != null && t.outputHash != null && runCatching {
                        vm.resolver.openFileDescriptor(Uri.parse(t.uri),"r")?.use { true } == true
                    }.getOrDefault(false)
            }.distinctBy { it.uri }
        }
    }
    var show by remember { mutableStateOf(false) }
    val select = picker(vm) { vm.select(it,auto = session) }
    val sample = vm.sample
    if (back != null) BackHandler { if (!vm.busy) { vm.clear(); back() } }
    LazyColumn(Modifier.fillMaxSize().testTag("E01").padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (back != null) TextButton({ vm.clear(); back() },enabled = !vm.busy) { Text("返回") }
                Text("调色",style = MaterialTheme.typography.headlineSmall)
            }
            vm.pending?.let { batch ->
                TextButton({ vm.result = batch; vm.message = ""; export() },enabled = !vm.running) { Text("继续上次导出") }
            }
            Box(Modifier.fillMaxWidth().aspectRatio(16f/9).background(Color(0xff28292b)),contentAlignment = Alignment.Center) {
                if (sample == null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(painterResource(R.drawable.ic_album),null,Modifier.size(48.dp))
                    Text("选择一张照片开始")
                } else Thumb(vm,sample,Modifier.fillMaxSize())
            }
            Button(select,Modifier.fillMaxWidth(),enabled = !vm.busy) {
                Text(if (vm.errors.isEmpty()) "选择本地照片" else "重新选择")
            }
            OutlinedButton({ show = true },Modifier.fillMaxWidth(),enabled = !vm.busy) { Text("从下载记录选择") }
            Notices(vm)
        }
        if (sample != null) {
            item {
                Text("样片 · ${sample.name} · ${sample.size}")
                if (vm.selected.size > 1) LazyRow {
                    items(vm.selected,key = { it.hash }) { s ->
                        Thumb(vm,s,Modifier.size(72.dp).clickable { vm.sample = s }
                            .border(2.dp,if (s == sample) MaterialTheme.colorScheme.primary else Color.Transparent))
                    }
                }
            }
            items(vm.selected,key = { it.hash }) { s ->
                Text(s.name+" · "+s.size+(if (s.temporary) " · 仅本次可用" else ""))
                if (s.nef) Text("提取内嵌 JPEG"+if (s.small) " · 这是相机内嵌的小尺寸预览" else "")
            }
            item {
                Button({ vm.open(session) },enabled = !vm.busy) {
                    Text(if (vm.selected.size > 1) "用样片调色，应用到 ${vm.selected.size} 张"
                        else if (sample.nef) "用预览图调色" else "开始调色")
                }
                if (vm.selected.size == 1 && sample.nef) TextButton({ vm.prepare(true); export() },
                    enabled = !vm.busy) { Text("仅保存 JPEG") }
            }
        }
        item { Text("最近下载",style = MaterialTheme.typography.titleMedium) }
        items(available.take(6),key = { it.taskId }) { t ->
            TextButton({ vm.select(listOf(t.pick()),auto = session) },enabled = !vm.busy) { Text(t.filename()) }
        }
    }
    if (show) {
        val checked = remember { mutableStateListOf<TransferTask>() }
        AlertDialog(onDismissRequest = { show = false },title = { Text("从下载记录选择") },text = {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                if (available.isEmpty()) item { Text("没有可用照片") }
                available.groupBy { java.text.DateFormat.getDateInstance().format(java.util.Date(it.created)) }
                    .forEach { (day,group) ->
                        item { Text(day) }
                        items(group,key = { it.taskId }) { t ->
                            TextButton({ if (!checked.remove(t)) checked.add(t) }) {
                                Text((if (t in checked) "✓ " else "")+t.filename())
                            }
                        }
                    }
            }
        },confirmButton = { TextButton({
            show = false
            vm.select(checked.map { it.pick() },auto = session)
        },enabled = checked.isNotEmpty()) { Text("选择 ${checked.size} 张") } })
    }
}
