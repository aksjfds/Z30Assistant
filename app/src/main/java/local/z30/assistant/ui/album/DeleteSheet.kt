package local.z30.assistant.ui.album

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.*
import local.z30.assistant.app.AppContainer
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.RemoteFile
import local.z30.assistant.catalog.*

@Composable
internal fun DeleteSheet(app: AppContainer, group: Group, dismiss: () -> Unit, finish: () -> Unit) {
    val guard = remember { DeleteGuard(app.clock::monotonicMillis) }
    val tasks by app.transfers.tasks.collectAsStateWithLifecycle()
    val session by app.sessions.state.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    var candidates by remember { mutableStateOf<List<RemoteFile>>(emptyList()) }
    var chosen by remember { mutableStateOf(setOf<RemoteFile>()) }
    var second by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(emptyList<String>()) }
    var result by remember { mutableStateOf<List<String>?>(null) }
    val scope = rememberCoroutineScope()
    fun cancel() { guard.cancel(); if (busy || result != null) finish() else dismiss() }
    fun reason(file: RemoteFile): String? = when {
        file.isProtected -> "文件受保护"
        tasks.any { it.blocksDeletion(file.ref) } -> "下载任务尚未结束"
        else -> null
    }
    DisposableEffect(guard) { onDispose { guard.cancel() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { cancel() }
    LaunchedEffect(guard) { delay(60_000); if (result == null) cancel() }
    LaunchedEffect(session, tasks) {
        val device = (session as? SessionState.Ready)?.device
        if (device?.epoch?.toString() != group.cover.epoch || chosen.any { reason(it) != null }) cancel()
    }
    LaunchedEffect(group) {
        try {
            val snapshot = group.files.map { entry ->
                val file = app.sessions.info(entry.ref())
                check(MediaEntry.from(app.sessions.requireCurrent(file.ref).identityDigest, file) == entry)
                file
            }
            candidates = app.sessions.prepareDeletion(snapshot)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { result = listOf("无法确认原文件，请重新选片") }
    }
    AlertDialog(onDismissRequest = { if (!busy) cancel() }, modifier = Modifier.testTag("A05"),
        title = { Text(when {
            result != null -> "模拟删除结果"
            second -> "永久删除 ${chosen.size} 个相机文件？"
            else -> "从相机删除 · 模拟文件"
        }) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (result != null) Text(result.orEmpty().joinToString("\n"))
                else {
                    Text("只删除当前模拟卡上的所选文件，不影响已下载的副本。")
                    for (file in candidates) {
                        if (second && file !in chosen) continue
                        val entry = group.files.single { it.ref() == file.ref }
                        val thumb by produceState<android.graphics.Bitmap?>(null, entry.key) {
                            value = app.thumbs.load(entry, true)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!second) Checkbox(file in chosen, {
                                chosen = if (it) chosen + file else chosen - file
                            }, Modifier.testTag("A05.pick.${entry.handle}"), enabled = reason(file) == null)
                            thumb?.let { Image(it.asImageBitmap(), null, Modifier.size(48.dp)) }
                            Text("卡 ${file.ref.storageId} · ${file.directory}/${file.name}\n" +
                                "${entry.kind.label} · ${file.size?.let { "$it B" } ?: "大小未知"} · ${reason(file) ?: "未保护"}",
                                Modifier.weight(1f).padding(6.dp))
                        }
                    }
                    if (second) Text("删除后无法从本应用恢复", color = MaterialTheme.colorScheme.error)
                    progress.forEach { Text(it) }
                }
            }
        }, dismissButton = {
            if (result == null) {
                TextButton({ cancel() }, Modifier.focusRequester(focus), enabled = !busy) { Text("取消") }
                LaunchedEffect(second) { if (second) focus.requestFocus() }
            }
        }, confirmButton = {
            when {
                result != null -> TextButton(finish) { Text("返回相册核对") }
                !second -> TextButton({ second = true }, Modifier.testTag("A05.next"),
                    enabled = chosen.isNotEmpty()) { Text("删除所选（${chosen.size}）") }
                else -> TextButton({
                    if (!busy) {
                        busy = true
                        scope.launch {
                            try {
                                guard.confirm(chosen.map { it.ref }.toSet())
                                val rows = app.transfers.deleteSamples(chosen.toList(), guard) { progress = it }
                                if (rows.all { it.endsWith(" · 已确认删除") }) finish() else result = rows
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { result = progress + "确认失效，请重新核对" }
                            finally { busy = false; guard.cancel() }
                        }
                    }
                }, Modifier.testTag("A05.confirm"), enabled = !busy,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text("确认永久删除")
                }
            }
        })
}
