package local.z30.assistant.ui.edit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import local.z30.assistant.edit.*
import local.z30.assistant.ui.shoot.Foreground
import local.z30.assistant.ui.transfer.Location

@Composable fun ExportScreen(vm: EditModel,back: () -> Unit,finish: () -> Unit) {
    val batch = vm.result
    var confirm by remember { mutableStateOf(false) }
    var drop by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf(false) }
    val relink = picker(vm,vm::relink)
    val choose = picker(vm) { vm.select(it,append = true) }
    Foreground(vm.running) { vm.pause() }
    fun exit() {
        if (vm.running) vm.pause()
        else if (!vm.busy) back()
    }
    BackHandler { exit() }
    if (location) Location(vm.app.transfers.storage,pick = {
        if (batch == null) vm.folder = it
        else vm.message = if (batch.folder == it) "目录已重新授权" else "批次仍使用原目录，请授权原位置"
        location = false
    }) { location = false }
    if (confirm) Confirm("取消所有剩余项目？已保存的副本保留","取消剩余","继续导出",{ confirm = false }) {
        confirm = false; vm.pause(true)
    }
    if (drop) Confirm("放弃上次未完成队列？已保存的副本保留","放弃队列",dismiss = { drop = false }) {
        drop = false; vm.forget()
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("E06")) {
        val count = batch?.items?.size ?: vm.selected.size
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ exit() }) { Text(if (vm.running) "暂停" else "返回") }
            Text(if (count == 1) "导出副本" else "批量导出 $count 张",style = MaterialTheme.typography.titleLarge)
        }
        Notices(vm)
        if (batch != null) {
            val current = vm.current
            if (vm.running) {
                val i = batch.items.indexOfFirst { it.id == current?.id }
                Text(if (i < 0) "正在准备" else "第 ${i+1} / $count 张 · ${current?.source?.name}")
                LinearProgressIndicator(progress = { batch.items.count { it.status != Outcome.Waiting }.toFloat()/count },
                    modifier = Modifier.fillMaxWidth())
                Button({ confirm = true }) { Text("取消剩余") }
            } else {
                var sizes by remember(batch) { mutableStateOf<List<Int>?>(null) }
                if (batch.resizable().isNotEmpty()) {
                    TextButton({ sizes = batch.smaller(remaining()) },Modifier.testTag("E06.resize")) {
                        Text("为内存不足的 ${batch.resizable().size} 项改选尺寸")
                    }
                }
                sizes?.let { options ->
                    AlertDialog(onDismissRequest = { sizes = null },title = { Text("仅缩小内存不足的项目") },
                        text = {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                if (options.isEmpty()) Text("当前内存没有可用尺寸，请释放内存再试")
                                options.forEach { scale ->
                                    val pixels = batch.resizable().joinToString("\n") {
                                        val s = it.source
                                        "${s.name} · ${batch.settings(s).geometry.bounds(s.size).size.scaled(scale)}"
                                    }
                                    TextButton({
                                        sizes = null
                                        if (scale in batch.smaller(remaining())) vm.run(batch.resizeFailed(scale))
                                        else vm.message = "可用内存已变化，请重新选择尺寸"
                                    }) { Text("缩至 1/$scale 并重试\n$pixels") }
                                }
                            }
                        },confirmButton = { TextButton({ sizes = null }) { Text("取消") } })
                }
                batch.items.firstOrNull { it.status == Outcome.Waiting && it.reason.isNotBlank() }
                    ?.let { Text(it.reason,color = MaterialTheme.colorScheme.error) }
                Text(if (batch.complete) "全部导出完成" else "仍有未完成项目")
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    fun has(state: Outcome) = batch.items.any { it.status == state }
                    if (has(Outcome.Waiting)) Button({ vm.run(batch.copy(retryIds = null)) }) { Text("继续导出") }
                    if (has(Outcome.Failed)) RetryFailed(batch,vm::run)
                    if (has(Outcome.Cancelled)) TextButton({ vm.run(batch.retry(Outcome.Cancelled)) }) { Text("继续已取消项") }
                    if (has(Outcome.Failed) || has(Outcome.Waiting) || has(Outcome.Cancelled)) {
                        TextButton(relink,enabled = !vm.busy) { Text("重新选择原件") }
                        TextButton({ location = true },enabled = !vm.busy) { Text("重新授权原目录") }
                    }
                    if (has(Outcome.Review)) TextButton({ vm.run(batch.retry(Outcome.Review)) }) { Text("重新核对") }
                }
            }
            ExportResults(batch,Modifier.weight(1f))
            if (!vm.running && !vm.busy) Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                if (vm.base != null) TextButton(back) { Text("继续编辑") }
                Button({
                    if (batch.complete) vm.forget()
                    // An older batch can finish while the current edit is still unsaved.
                    if (vm.unsaved && vm.base != null) back()
                    else {
                        finish()
                        vm.clear()
                    }
                }) { Text(if (batch.complete) "完成" else "保留队列并返回") }
            }
        } else if (vm.selected.isNotEmpty()) {
            val sample = vm.sample ?: return@Column
            val available = remember(vm.selected,vm.recipe,vm.sync,vm.extract) {
                if (vm.extract) listOf(1) else {
                    val memory = remaining()
                    vm.selected.map {
                        feasible(vm.recipe.forItem(sample.hash == it.hash,vm.sync).geometry.bounds(it.size).size,memory)
                    }.reduce { a,b -> a.intersect(b.toSet()).toList() }
                }
            }
            LazyColumn(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Thumb(vm,sample,Modifier.fillMaxWidth().height(138.dp),if (vm.extract) null else vm.recipe)
                    Text("来源 $count 张 · "+if (vm.extract) "原样复制内嵌 JPEG" else "JPEG · 质量 95")
                    if (!vm.extract) {
                        TextButton(choose,enabled = !vm.busy) { Text("添加照片") }
                        if (count > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(vm.sync,{ vm.sync = it })
                            Text("同步裁剪和旋转 · 可能裁掉边缘")
                        }
                        if (vm.factor !in available) Text("可用内存不足，请选择较小尺寸",color = MaterialTheme.colorScheme.error)
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            available.forEach { f ->
                                val size = vm.recipe.geometry.bounds(sample.size).size.scaled(f)
                                TextButton({ vm.factor = f }) { Text((if (vm.factor == f) "✓ " else "")+size) }
                            }
                        }
                    }
                    TextButton({ location = true }) { Text("保存位置 · ${vm.folder.ifBlank { "请选择目录" }}") }
                    if (vm.pending != null) {
                        Text("有未完成的批次。可以先继续该批次，或放弃剩余项目。")
                        TextButton({ vm.result = vm.pending }) { Text("继续上次导出") }
                        TextButton({ drop = true }) { Text("放弃未完成队列") }
                    }
                }
                items(vm.selected,key = { it.hash }) { s ->
                    val r = vm.recipe.forItem(s.hash == sample.hash,vm.sync)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (vm.sync && s != sample) Thumb(vm,s,Modifier.size(68.dp),r)
                        Column(Modifier.weight(1f)) {
                            Text(s.name)
                            Text(if (vm.extract) s.size.toString() else r.geometry.bounds(s.size).size.scaled(vm.factor).toString())
                            if (s.small) Text("这是相机内嵌的小尺寸预览")
                            if (s.temporary) Text("仅本次可用")
                        }
                        if (s != sample) TextButton({ vm.selected = vm.selected-s },enabled = !vm.busy) { Text("移除") }
                    }
                }
            }
            Button({ vm.run(vm.freeze()) },Modifier.fillMaxWidth().testTag("E06.export"),
                enabled = !vm.running && !vm.busy && vm.ready && vm.pending == null &&
                    vm.folder.isNotBlank() && vm.factor in available) { Text("导出 $count 张") }
        } else Text("请返回调色页重新选择照片")
    }
}

@Composable fun RetryFailed(batch: Batch, run: (Batch) -> Unit) {
    Button({ run(batch.retry(Outcome.Failed)) },Modifier.testTag("E06.retry")) { Text("仅重试失败项") }
}

@Composable fun ExportResults(batch: Batch,modifier: Modifier = Modifier) {
    LazyColumn(modifier,verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("目录 · ${batch.folder}") }
        listOf(Outcome.Done to "成功",Outcome.Failed to "失败",Outcome.Cancelled to "取消",
            Outcome.Review to "待核对",Outcome.Waiting to "待处理").forEach { (status,label) ->
            val group = batch.items.filter { it.status == status }
            if (group.isNotEmpty()) {
                item { Text("$label ${group.size}",style = MaterialTheme.typography.titleMedium) }
                items(group,key = { it.id }) { row ->
                    var expanded by remember { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 6.dp)) {
                        Text(row.actual ?: row.source.name)
                        if (expanded) {
                            if (row.reason.isNotEmpty()) Text(row.reason,color = MaterialTheme.colorScheme.error)
                            row.uri?.let { Text(it) }
                        }
                    }
                }
            }
        }
    }
}
