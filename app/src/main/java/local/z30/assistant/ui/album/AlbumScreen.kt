package local.z30.assistant.ui.album

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import local.z30.assistant.R
import local.z30.assistant.app.AppContainer
import local.z30.assistant.catalog.*
import local.z30.assistant.ui.components.*
import local.z30.assistant.ui.transfer.DownloadSheet

class AlbumSelection : androidx.lifecycle.ViewModel() {
    var keys by mutableStateOf(arrayListOf<String>())
    var active by mutableStateOf(false)
}

@Composable
fun AlbumScreen(app: AppContainer? = null, onTransfer: () -> Unit = {}, onContinue: () -> Unit) {
    if (app == null) { EmptyAlbum(onContinue); return }
    val catalog = app.catalog
    LaunchedEffect(app) { withContext(Dispatchers.IO) { catalog.observe() } }
    val state by catalog.state.collectAsStateWithLifecycle()
    val ratings by remember(app) { app.database.ratings().observe() }.collectAsStateWithLifecycle(emptyList())
    val tasks by app.transfers.tasks.collectAsStateWithLifecycle()
    val saved = remember(tasks) { tasks.filter { it.uri != null && it.phase.terminal() }.map { it.source.key }.toSet() }
    val stars = remember(ratings) { ratings.associateBy { it.fingerprint } }
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    var favorite by rememberSaveable { mutableStateOf(false) }
    var minimum by rememberSaveable { mutableIntStateOf(0) }
    val filter = Filter(kind, favorite, minimum)
    val groups = remember(state.files, filter, stars) { PairResolver.groups(state.files, filter, stars) }
    val byDate = remember(groups) { groups.groupBy { it.cover.day() } }
    val selection: AlbumSelection = androidx.lifecycle.viewmodel.compose.viewModel()
    var selected by selection::keys
    var selecting by selection::active
    var panel by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<List<Group>>(emptyList()) }
    var initial by remember { mutableIntStateOf(0) }
    var compare by remember { mutableStateOf(false) }
    var download by remember { mutableStateOf<List<Group>>(emptyList()) }
    val lookup = remember(groups) { groups.associateBy { it.key } }
    val picked = selected.mapNotNull(lookup::get)
    fun clear() { selected = arrayListOf(); selecting = false }
    fun toggle(key: String) {
        selected = ArrayList(if (key in selected) selected - key else selected + key)
        selecting = true
    }
    LaunchedEffect(filter, state.scanning) {
        if (!state.scanning) selected = ArrayList(selected.filter { it in lookup })
    }
    LaunchedEffect(state.online) { if (!state.online) { clear(); download = emptyList() } }
    BackHandler(selecting) { clear() }
    if (state.files.isEmpty() && !state.online && state.hint != "读取目录失败，请刷新") {
        EmptyAlbum(onContinue)
        return
    }
    val grid = rememberLazyStaggeredGridState()
    if (detail.isNotEmpty()) {
        Viewer(app, detail, initial, compare, stars, state.online, { download = listOf(it) }) { detail = emptyList() }
    } else Column(Modifier.fillMaxSize().testTag("A01")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("相册", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ catalog.reload() }) { Text("刷新") }
            TextButton({ panel = true }) { Text("筛选") }
            TextButton({ if (selecting) clear() else selecting = true }) { Text(if (selecting) "取消" else "选择") }
        }
        FormatBar(kind) { kind = it }
        if (state.scanning) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("已读取 ${state.files.size} 个文件 · 请等待索引完成", Modifier.padding(8.dp))
        }
        if (!state.online) TextButton(onContinue, Modifier.testTag("A01.continue")) { Text("去连接") }
        if (state.hint.isNotEmpty()) Text(state.hint, Modifier.padding(12.dp))
        if (groups.isEmpty() && state.files.isNotEmpty()) {
            TextButton({ kind = null; favorite = false; minimum = 0 }) { Text("无匹配项，清除筛选") }
        }
        LazyVerticalStaggeredGrid(StaggeredGridCells.Adaptive(112.dp), state = grid,
            modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalItemSpacing = 2.dp) {
            byDate.forEach { (date, rows) ->
                item(key = date, span = StaggeredGridItemSpan.FullLine) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("$date  ·  ${rows.size} 组", Modifier.weight(1f))
                        if (selecting) TextButton({ selected = ArrayList((selected + rows.map { it.key }).distinct()) },
                            enabled = !state.scanning) { Text("当天全选") }
                    }
                }
                items(rows, key = { it.key }) { g ->
                    val number = selected.indexOf(g.key) + 1
                    Tile(app, g, state.online, number, stars[g.cover.ratingKey()]?.favorite == true,
                        g.files.count { it.key in saved }, { toggle(g.key) }) {
                        if (selecting) toggle(g.key) else {
                            initial = groups.indexOf(g)
                            compare = false
                            detail = groups
                        }
                    }
                }
            }
        }
        if (selecting) {
            val expanded = picked.flatMap { it.expand(Kind.JPEG) }
            val unknown = expanded.count { it.size == null }
            Text("${picked.size} 组 · ${expanded.size} 个文件 · %.1f MB".format(expanded.sumOf { it.size ?: 0L } / 1e6) +
                if (unknown > 0) "，另 $unknown 个大小未知" else "")
            val keys = groups.map { it.key }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({ selected = ArrayList(keys) }, enabled = !state.scanning) { Text("全选") }
                TextButton({ selected = ArrayList(keys - selected.toSet()) }, enabled = !state.scanning) { Text("反选") }
                TextButton({ selected = arrayListOf() }) { Text("清空") }
                TextButton({ compare = true; initial = 0; detail = picked },
                    enabled = picked.size == 2 && picked.none { it.cover.kind == Kind.VIDEO }) { Text("对比") }
                Button({ download = picked }, Modifier.testTag("A02.download"), enabled = state.online && picked.isNotEmpty()) {
                    Text("下载所选 ${picked.size} 组")
                }
            }
        }
    }
    if (panel) {
        var draft by remember { mutableStateOf(filter) }
        AlertDialog(onDismissRequest = { panel = false }, title = { Text("筛选照片") }, text = {
            Column(Modifier.testTag("A02")) {
                FormatBar(draft.kind) { draft = draft.copy(kind = it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(draft.favorite, { draft = draft.copy(favorite = it) })
                    Text("仅收藏")
                }
                Text("最低星级  ${draft.stars}")
                Slider(draft.stars.toFloat(), { draft = draft.copy(stars = it.toInt()) }, valueRange = 0f..5f, steps = 4)
                TextButton({ draft = Filter() }) { Text("重置") }
            }
        }, confirmButton = {
            TextButton({ kind = draft.kind; favorite = draft.favorite; minimum = draft.stars; panel = false }) {
                Text("显示 ${PairResolver.groups(state.files, draft, stars).size} 组")
            }
        }, dismissButton = { TextButton({ panel = false }) { Text("取消") } })
    }
    if (download.isNotEmpty()) DownloadSheet(app, download, { download = emptyList() }) {
        download = emptyList(); detail = emptyList(); clear(); onTransfer()
    }
}

@Composable private fun EmptyAlbum(back: () -> Unit) {
    PageScaffold("A01", stringResource(R.string.album)) {
        StatePanel(ImageVector.vectorResource(R.drawable.ic_album), stringResource(R.string.album_title),
            stringResource(R.string.album_hint)) {
            PrimaryAction(stringResource(R.string.go_camera), "A01.continue", back)
        }
    }
}

@Composable private fun FormatBar(kind: Kind?, change: (Kind?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf<Kind?>(null) + Kind.entries).forEach { k ->
            FilterChip(kind == k, { change(k) }, Modifier.testTag("format.${k?.name}"), label = { Text(k?.label ?: "全部") })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tile(app: AppContainer?, g: Group, online: Boolean, number: Int, favorite: Boolean, saved: Int,
         longClick: () -> Unit, click: () -> Unit) {
    val f = g.cover
    val bitmap by produceState<android.graphics.Bitmap?>(null, f.key, online) { value = app?.thumbs?.load(f, online) }
    val ratio = ((f.width ?: 1).toFloat() / (f.height ?: 1)).coerceIn(.65f, 1.8f)
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).background(Color(0xff263340))
        .testTag("A01.file.${f.handle}").combinedClickable(onLongClick = longClick, onClick = click)) {
        bitmap?.let { Image(it.asImageBitmap(), f.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Text(f.kind.label, Modifier.align(Alignment.Center), color = Color.White)
        val label = if (g.files.size == 2) "J+N" else if (f.kind == Kind.JPEG) "" else f.kind.label
        if (label.isNotEmpty()) BadgeText(label, Modifier.align(Alignment.BottomStart))
        if (number > 0) BadgeText(number.toString(), Modifier.align(Alignment.TopEnd))
        if (favorite) BadgeText("♥", Modifier.align(Alignment.TopStart))
        if (saved > 0) BadgeText(if (saved == g.files.size) "✓" else "1/2", Modifier.align(Alignment.BottomEnd))
    }
}

@Composable private fun BadgeText(text: String, modifier: Modifier) {
    Text(text, modifier.background(Color.Black.copy(alpha = .7f)).padding(4.dp), color = Color.White,
        style = MaterialTheme.typography.labelMedium)
}
