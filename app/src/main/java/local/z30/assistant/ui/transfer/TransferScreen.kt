package local.z30.assistant.ui.transfer

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.UUID
import kotlinx.coroutines.*
import local.z30.assistant.R
import local.z30.assistant.app.AppContainer
import local.z30.assistant.catalog.*
import local.z30.assistant.transfer.*
import local.z30.assistant.ui.components.*

private fun size(n: Long?) = n?.let { "%.2f MB".format(it / 1e6) } ?: "大小未知"

@Composable internal fun Location(storage: TransferStorage, pick: ((String) -> Unit)? = null, close: () -> Unit) {
    val current by storage.folder.collectAsStateWithLifecycle()
    val once by storage.temporary.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val uri = data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null && uri != null) scope.launch {
            error = !withContext(Dispatchers.IO) { runCatching { storage.choose(uri, data.flags, pick == null) }.getOrDefault(false) }
            if (!error) pick?.invoke(uri.toString())
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("保存位置") }, text = {
        Column(Modifier.testTag("T04").verticalScroll(rememberScrollState())) {
            Text(current.ifBlank { "请选择可写目录" })
            if (once) Text("仅本次可用")
            Text(if (pick == null) "仅影响之后确认的任务" else "仅用于这次保存，默认位置保持不变")
            if (Build.VERSION.SDK_INT >= 29) TextButton({ if (pick == null) storage.reset() else pick(DEFAULT_FOLDER) }) { Text("使用系统默认目录") }
            TextButton({
                runCatching { picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)) }.onFailure { error = true }
            }) { Text("选择其他目录") }
            if (error) Text("目录无法读写，已保留原位置")
        }
    }, confirmButton = { TextButton(close) { Text("完成") } })
}

@Composable
fun DownloadSheet(app: AppContainer, groups: List<Group>, cancel: () -> Unit, accepted: () -> Unit) {
    val jobs = app.transfers
    val folder by jobs.storage.folder.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pair by remember { mutableStateOf<Kind?>(Kind.JPEG) }
    var small by remember { mutableStateOf(jobs.defaultSmall.value) }
    var exclude by remember { mutableStateOf(false) }
    var show by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val all = groups.flatMap { it.expand(pair) }
    val files = if (small) all.filter { it.kind == Kind.JPEG } else all
    val excluded = all.size - files.size
    val total = files.sumOf { it.size ?: 0L }
    val unknown = files.count { it.size == null }
    val writable by produceState(false, folder, location) {
        value = false
        value = withContext(Dispatchers.IO) { jobs.storage.writable(folder) }
    }
    val space = LocalContext.current.filesDir.usableSpace
    val enough = space > total + (files.maxOfOrNull { it.size ?: 0L } ?: 0L) + 8_388_608L
    if (location) Location(jobs.storage) { location = false }
    else AlertDialog(onDismissRequest = { if (!submitting) cancel() }, title = { Text("确认下载 · ${groups.size} 组") },
        text = {
            Column(Modifier.testTag("T02").verticalScroll(rememberScrollState())) {
                if (groups.any { it.files.size == 2 }) {
                    Text("双格式照片")
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        listOf(Kind.JPEG, Kind.NEF, null).forEach { k ->
                            FilterChip(pair == k, { pair = k; exclude = false }, label = { Text(k?.label ?: "两者") })
                        }
                    }
                }
                Row {
                    FilterChip(!small, { small = false }, label = { Text("原片") })
                    FilterChip(small, { small = true; exclude = false }, label = { Text("压缩副本") })
                }
                if (small) Text("先读取原图，再在手机生成长边不超过 2048 像素、质量 85 的副本，不节省相机传输流量。")
                if (excluded > 0) TextButton({ exclude = true }) {
                    Text(if (exclude) "已排除 $excluded 项" else "仅保留 JPEG，排除 $excluded 项")
                }
                TextButton({ location = true }) { Text(folder.ifEmpty { "选择保存位置" }) }
                Text("已知 ${size(total)}" + if (unknown > 0) "，另 $unknown 个大小未知" else "")
                TextButton({ show = !show }) { Text(if (show) "收起" else "查看文件清单") }
                if (show) Text(files.joinToString("\n") { it.directory + "/" + it.name })
                if (!writable) Text("请重新选择可读写的保存位置")
                if (!enough) Text("手机剩余空间不足")
                if (error.isNotBlank()) Text(error)
            }
        }, confirmButton = {
            Button({
                submitting = true
                val snapshot = files.toList()
                val destination = folder
                val recipe = small
                scope.launch {
                    if (runCatching { jobs.enqueue(snapshot, destination, recipe) }.getOrDefault(false)) {
                        app.runTransfers()
                        accepted()
                    } else { error = "任务已存在或会话失效，请返回核对"; submitting = false }
                }
            }, Modifier.testTag("T02.confirm"), enabled = !submitting && folder.isNotEmpty() && writable && enough &&
                files.isNotEmpty() && (excluded == 0 || exclude)) { Text("下载 ${files.size} 个文件") }
        }, dismissButton = { TextButton(cancel, enabled = !submitting) { Text("取消") } })
}

@Composable
fun TransferScreen(app: AppContainer, edit: (TransferTask) -> Unit, onContinue: () -> Unit) {
    val jobs = app.transfers
    val rows by jobs.tasks.collectAsStateWithLifecycle()
    val rate by jobs.rate.collectAsStateWithLifecycle()
    val progress by jobs.progress.collectAsStateWithLifecycle()
    val folder by jobs.storage.folder.collectAsStateWithLifecycle()
    val small by jobs.defaultSmall.collectAsStateWithLifecycle()
    val notice by jobs.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var askNotifications by remember {
        mutableStateOf(!app.sessions.simulated && Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        askNotifications = !granted
        jobs.message.value = if (granted) "" else "已关闭通知，仍可在本页管理传输"
    }
    var history by rememberSaveable { mutableStateOf(false) }
    var id by rememberSaveable { mutableStateOf<String?>(null) }
    var location by remember { mutableStateOf(false) }
    var cancelBatch by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    if (location) Location(jobs.storage) { location = false }
    val focus by jobs.focus.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    LaunchedEffect(focus, rows) {
        val address = focus ?: return@LaunchedEffect
        if (rows.isEmpty()) return@LaunchedEffect
        val target = rows.find(address::matches)
        id = null
        history = target == null || target.phase.terminal()
        if (target != null) {
            val eligible = rows.filter { it.phase.terminal() == history }
            val ordered = if (history) eligible.sortedByDescending { it.updated } else eligible
            val offset = ordered.groupBy { it.batchId }.entries.takeWhile { it.key != target.batchId }
                .sumOf { it.value.size + 1 }
            listState.scrollToItem(offset + 1)
        }
        jobs.focus.value = null
    }
    val task = rows.find { it.taskId == id }
    if (task != null) {
        BackHandler { id = null }
        TaskDetail(app, task, edit, progress?.takeIf { it.first == id }?.second ?: task.bytes) { id = null }
        return
    }
    val batch = cancelBatch
    if (batch != null) AlertDialog(onDismissRequest = { cancelBatch = null },
        title = { Text("取消本批未完成任务？") },
        text = { Text("共 ${rows.count { it.batchId == batch && !it.phase.terminal() }} 项，已保存文件保留。") },
        confirmButton = { TextButton({ scope.launch { jobs.cancel(UUID.fromString(batch)) }; cancelBatch = null }) { Text("取消本批") } },
        dismissButton = { TextButton({ cancelBatch = null }) { Text("返回") } })
    val active = rows.filterNot { it.phase.terminal() }
    val shown = if (history) rows.filter { it.phase.terminal() }.sortedByDescending { it.updated } else active
    LazyColumn(Modifier.fillMaxSize().testTag("T01").padding(horizontal = 16.dp),state = listState) {
        item("transfer-header") {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("传输", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton({ location = true }) { Text("保存位置") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(folder.ifEmpty { "尚未选择保存目录" }, Modifier.weight(1f), maxLines = 2)
                    TextButton({ jobs.defaultSmall.value = !small }) { Text(if (small) "下次 · 压缩副本" else "下次 · 原片") }
                }
                if (askNotifications && Build.VERSION.SDK_INT >= 33) TextButton({
                    notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }) { Text("允许显示后台传输进度") }
                if (notice.isNotEmpty()) Text(notice, color = MaterialTheme.colorScheme.error)
                if (rows.isNotEmpty()) TextButton(onContinue, Modifier.testTag("T01.continue")) { Text("去相册选片") }
                if (rows.isEmpty()) {
                    StatePanel(ImageVector.vectorResource(R.drawable.ic_transfer), stringResource(R.string.transfer_title),
                        stringResource(R.string.transfer_hint)) {
                        PrimaryAction(stringResource(R.string.go_album), "T01.continue", onContinue)
                    }
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        FilterChip(!history, { history = false }, label = { Text("进行中 ${active.size}") })
                        FilterChip(history, { history = true }, Modifier.testTag("T01.history"), label = { Text("历史") })
                    }
                    if (!history && active.isEmpty()) Text("已处理完毕，请查看历史")
                }
            }
        }
        shown.groupBy { it.batchId }.forEach { (key, list) ->
            val full = rows.filter { it.batchId == key }
            val paused = list.any { it.pauseRequested || it.phase == Phase.Paused }
            item(key) {
                Text(full.groupingBy { it.phase.label }.eachCount().entries.joinToString(" · ") { "${it.key} ${it.value}" },
                    style = MaterialTheme.typography.labelLarge)
                if (!history && list.any { !it.source.key.startsWith("local:") && it.phase != Phase.NeedsReview }) Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton({ scope.launch { jobs.pause(key, !paused); if (paused) app.runTransfers() } }, Modifier.testTag("T01.pause")) {
                        Text(if (paused) "继续" else "当前文件完成后暂停")
                    }
                    TextButton({ cancelBatch = key }) { Text("取消本批") }
                }
            }
            items(list, key = { it.taskId }) { t ->
                TaskRow(t, progress?.takeIf { it.first == t.taskId }?.second ?: t.bytes, rate) { id = t.taskId }
            }
        }
    }
}

@Composable fun TaskRow(t: TransferTask, count: Long, rate: Long = 0L, click: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = click).padding(vertical = 12.dp)) {
        Text(t.filename(), style = MaterialTheme.typography.titleMedium)
        Text(t.phase.label + " · " + size(count) + " / " + size(t.source.size))
        if (t.pauseRequested && t.phase == Phase.Copying) Text("本文件完成后将暂停")
        if (t.phase == Phase.Copying) {
            val total = t.source.size
            if (count > 0 && rate > 0) Text(size(rate) + "/s" +
                if (total != null) " · 约 ${(total - count).coerceAtLeast(0) / rate} 秒" else "")
            if (count == 0L) Text("正在等待相机返回数据")
            if (total != null && total > 0) LinearProgressIndicator(progress = { (count.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (t.reason.isNotEmpty()) Text(t.reason)
    }
    HorizontalDivider()
}

@Composable private fun TaskDetail(app: AppContainer, t: TransferTask, edit: (TransferTask) -> Unit, count: Long, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val jobs = app.transfers
    var missing by remember { mutableStateOf(false) }
    var saveCopy by remember { mutableStateOf(false) }
    var reselect by remember { mutableStateOf(false) }
    var approval by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf(t.destination) }
    LaunchedEffect(t.uri, t.phase) {
        if (t.phase in setOf(Phase.Done, Phase.Skipped)) missing = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openInputStream(Uri.parse(checkNotNull(t.uri)))?.use { false } ?: true }
                .getOrDefault(true)
        }
    }
    if (reselect) Location(jobs.storage, pick = {
        destination = it
        reselect = false
        approval = true
    }) { reselect = false }
    if (approval) AlertDialog(onDismissRequest = { approval = false }, title = { Text("仅更新本批未完成项？") },
        text = { Text("$destination。保留暂停设置，不移动已发布、正在写入或待核对的文件。") },
        dismissButton = { TextButton({ approval = false }) { Text("取消") } },
        confirmButton = { TextButton({
            scope.launch {
                if (jobs.reauthorize(t, destination)) app.runTransfers() else jobs.message.value = "目录不可写或任务已存在"
                approval = false
                close()
            }
        }) { Text("确认") } })
    if (saveCopy) AlertDialog(onDismissRequest = { saveCopy = false },
        title = { Text("另存一份已校验的副本？") },
        text = { Text("原目标保持不动，可能产生重复文件。新位置为 " + jobs.storage.folder.value) },
        dismissButton = { TextButton({ saveCopy = false }) { Text("取消") } },
        confirmButton = { TextButton({
            saveCopy = false
            app.scope.launch {
                jobs.message.value = if (runCatching { jobs.saveSeparate(t) }.getOrDefault(false)) "新副本已保存，原记录仍待核对" else "暂存文件或目标不可用，未确认保存"
            }
            close()
        }) { Text("另存新副本") } })
    PageScaffold("T03", "任务详情") {
        TextButton(close) { Text("返回") }
        val thumbnail by produceState<android.graphics.Bitmap?>(null, t.source.key) {
            if (!t.source.key.startsWith("local:")) value = app.thumbs.load(t.source, false)
        }
        thumbnail?.let { androidx.compose.foundation.Image(it.asImageBitmap(), t.source.name, Modifier.height(92.dp)) }
        TaskRow(t, count) {}
        Text("尝试 ${t.attempt} · ${t.source.directory}/${t.source.name}")
        Text("输入 ${size(t.bytes)} · 输出 ${size(t.outputSize)}")
        Text("创建 ${java.util.Date(t.created)}\n更新 ${java.util.Date(t.updated)}")
        Text(t.uri ?: t.destination)
        if (t.verification.isNotEmpty()) Text(t.verification)
        t.outputHash?.let { Text("SHA-256  $it") }
        if (!missing && t.uri != null && t.outputHash != null && t.phase in setOf(Phase.Done,Phase.Skipped) &&
            t.source.kind != Kind.VIDEO) TextButton({ edit(t) },Modifier.testTag("T03.edit")) { Text("调色") }
        when (t.phase) {
            Phase.Done, Phase.Skipped -> TextButton({
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(checkNotNull(t.uri)))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { missing = true }
            }) { Text(if (missing) "本地文件已不可用" else "打开文件") }
            Phase.NeedsReview -> {
                TextButton({ scope.launch(Dispatchers.IO) { jobs.reconcile(t) } }) { Text("重新核对") }
                if (t.outputHash != null) TextButton({ saveCopy = true }) { Text("另存新副本") }
            }
            Phase.WaitingPermission -> TextButton({ reselect = true }) { Text("重新授权") }
            Phase.Failed, Phase.WaitingDevice -> TextButton({
                scope.launch {
                    runCatching { jobs.retry(t) }.onFailure { jobs.message.value = "无法核对原文件，请重新连接" }
                    app.runTransfers()
                    close()
                }
            }) { Text("从头重试") }
            else -> Unit
        }
        if (!t.phase.terminal() && t.phase !in setOf(Phase.Publishing, Phase.NeedsReview))
            TextButton({ scope.launch { jobs.cancelOne(t) } }) { Text("取消此项") }
    }
}
