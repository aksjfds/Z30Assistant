package local.z30.assistant.ui.album

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import local.z30.assistant.app.AppContainer
import local.z30.assistant.catalog.*
import local.z30.assistant.data.Rating
import local.z30.assistant.transfer.*

private val zoomSaver = listSaver<Zoom,Float>(
    save = { listOf(it.scale,it.x,it.y) }, restore = { Zoom(it[0],it[1],it[2]) })

data class Zoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun change(factor: Float, dx: Float, dy: Float): Zoom {
        val s = (scale * factor).coerceIn(1f, 8f)
        val limit = (s - 1) / (2 * s)
        return Zoom(s, (x + dx / s).coerceIn(-limit, limit), (y + dy / s).coerceIn(-limit, limit))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun Photo(app: AppContainer, file: MediaEntry, online: Boolean, zoom: Zoom,
                               high: Bitmap?, region: RegionPreview?, change: (Zoom) -> Unit, toggle: () -> Unit) {
    val thumb by produceState<Bitmap?>(null, file.key, online) { value = app.thumbs.load(file, online) }
    val bitmap = high ?: thumb
    val current by rememberUpdatedState(zoom)
    val show by rememberUpdatedState(toggle)
    val update by rememberUpdatedState(change)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (bitmap == null) { Text("暂无预览", color = Color.White); return@BoxWithConstraints }
        val ratio = minOf(constraints.maxWidth.toFloat() / bitmap.width, constraints.maxHeight.toFloat() / bitmap.height)
        val w = bitmap.width * ratio
        val h = bitmap.height * ratio
        val viewportW = constraints.maxWidth.toFloat()
        val viewportH = constraints.maxHeight.toFloat()
        val pinch = Modifier.pointerInput(file.key, w, h) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var z = current
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.size > 1 || z.scale > 1f) {
                        val center = event.calculateCentroid(useCurrent = false)
                        val delta = event.calculatePan()
                        val factor = event.calculateZoom()
                        if (center != Offset.Unspecified && w > 0 && h > 0 &&
                            (factor != 1f || delta != Offset.Zero)) {
                            val ratioChange = (z.scale * factor).coerceIn(1f, 8f) / z.scale
                            val move = delta + (center - Offset(viewportW / 2, viewportH / 2)) * (1f - ratioChange)
                            z = z.change(factor, move.x / w, move.y / h)
                            update(z)
                            event.changes.forEach { it.consume() }
                        }
                    }
                } while (event.changes.any { it.pressed })
            }
        }
        val dx = ((w * zoom.scale - constraints.maxWidth) / 2f).coerceAtLeast(0f)
        val dy = ((h * zoom.scale - constraints.maxHeight) / 2f).coerceAtLeast(0f)
        val sw = w * zoom.scale
        val sh = h * zoom.scale
        val originX = (viewportW - sw) / 2 + (zoom.x * sw).coerceIn(-dx, dx)
        val originY = (viewportH - sh) / 2 + (zoom.y * sh).coerceIn(-dy, dy)
        var tile by remember(region) { mutableStateOf<Region?>(null) }
        LaunchedEffect(region, zoom, viewportW, viewportH) {
            tile = null
            if (region != null && zoom.scale > 1f && sw > 0 && sh > 0) {
                delay(70)
                tile = withContext(Dispatchers.IO) {
                    runCatching { region.region(-originX / sw, -originY / sh,
                        (viewportW - originX) / sw, (viewportH - originY) / sh) }.getOrNull()
                }
            }
        }
        Box(Modifier.fillMaxSize().then(pinch)
            .pointerInput(file.key) {
                detectTapGestures(onTap = { show() }, onDoubleTap = {
                    update(if (current.scale > 1f) Zoom() else Zoom(2f))
                })
            }) {
            Image(bitmap.asImageBitmap(), file.name, Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = (zoom.x * w * zoom.scale).coerceIn(-dx, dx)
                translationY = (zoom.y * h * zoom.scale).coerceIn(-dy, dy)
            })
            tile?.let { r ->
                Canvas(Modifier.fillMaxSize()) {
                    drawImage(r.bitmap.asImageBitmap(),
                        dstOffset = IntOffset((originX + r.left * sw).roundToInt(), (originY + r.top * sh).roundToInt()),
                        dstSize = IntSize(((r.right - r.left) * sw).roundToInt(), ((r.bottom - r.top) * sh).roundToInt()))
                }
            }
        }
    }
}

@Composable private fun Compare(app: AppContainer, groups: List<Group>, online: Boolean, close: () -> Unit) {
    var synced by rememberSaveable { mutableStateOf(true) }
    var a by rememberSaveable(stateSaver = zoomSaver) { mutableStateOf(Zoom()) }
    var b by rememberSaveable(stateSaver = zoomSaver) { mutableStateOf(Zoom()) }
    var active by rememberSaveable { mutableIntStateOf(0) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    @Composable fun pane(index: Int, modifier: Modifier) {
        val f = groups[index].cover
        val zoom = if (index == 0) a else b
        Box(modifier.testTag("A04.pane.$index").semantics {
            stateDescription = "缩放 ${zoom.scale}，偏移 ${zoom.x}，${zoom.y}"
        }.border(1.dp, if (index == active) MaterialTheme.colorScheme.primary else Color.Gray)) {
            Box(Modifier.padding(2.dp)) {
                Photo(app, f, online, zoom, null, null, {
                    active = index
                    if (synced || index == 0) a = it
                    if (synced || index == 1) b = it
                }) { active = index }
            }
            Text((if (index == 0) "A" else "B") + " · " + f.name + "  %.1f×".format(zoom.scale),
                Modifier.background(Color.Black.copy(alpha = .65f)).padding(6.dp), color = Color.White)
        }
    }
    Column(Modifier.fillMaxSize().testTag("A04")) {
        if (landscape) Row(Modifier.weight(1f)) { pane(0, Modifier.weight(1f)); pane(1, Modifier.weight(1f)) }
        else Column(Modifier.weight(1f)) { pane(0, Modifier.weight(1f)); pane(1, Modifier.weight(1f)) }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Switch(synced, { synced = it; if (it) { if (active == 0) b = a else a = b } },
                Modifier.semantics { contentDescription = "同步缩放" })
            Text("同步缩放")
            TextButton({ a = Zoom(); b = Zoom() }) { Text("复位") }
            TextButton(close) { Text("完成") }
        }
    }
}

@Composable
fun Viewer(app: AppContainer, groups: List<Group>, start: Int, compare: Boolean, ratings: Map<String, Rating>,
           online: Boolean, download: (Group) -> Unit, close: () -> Unit) {
    BackHandler(onBack = close)
    if (compare) { Compare(app, groups, online, close); return }
    val pager = rememberPagerState(initialPage = start) { groups.size }
    val group = groups[pager.currentPage.coerceIn(groups.indices)]
    var choice by rememberSaveable(group.key) { mutableIntStateOf(0) }
    val f = group.files.getOrElse(choice) { group.cover }
    val rating = ratings[f.ratingKey()] ?: Rating(f.ratingKey())
    val scope = rememberCoroutineScope()
    val dir = LocalContext.current.cacheDir
    var zoom by rememberSaveable(f.key,stateSaver = zoomSaver) { mutableStateOf(Zoom()) }
    var high by remember(f.key) { mutableStateOf<Bitmap?>(null) }
    var info by remember(f.key) { mutableStateOf(false) }
    var details by remember(f.key) { mutableStateOf("") }
    var confirm by remember(f.key) { mutableStateOf(false) }
    var load by remember(f.key) { mutableStateOf(false) }
    var controls by rememberSaveable { mutableStateOf(true) }
    BackHandler(zoom.scale > 1f) { zoom = Zoom() }
    var region by remember(f.key) { mutableStateOf<RegionPreview?>(null) }
    var reading by remember(f.key) { mutableStateOf(false) }
    var received by remember(f.key) { mutableLongStateOf(0L) }
    var score by remember(f.key) { mutableStateOf(false) }
    LaunchedEffect(load, f.key, online) {
        if (!load || !online) return@LaunchedEffect
        val owned = PreviewFiles(dir)
        try {
            reading = true
            received = 0
            details = "正在读取临时原件…"
            val result = withContext(Dispatchers.IO) {
                check(dir.usableSpace > (f.size ?: 0L) + 16_777_216L)
                val file = owned.newFile()
                val device = app.sessions.requireCurrent(f.ref())
                check(MediaEntry.from(device.identityDigest, app.sessions.info(f.ref())) == f)
                val job = currentCoroutineContext()
                val copy = app.sessions.copyOriginal(f.ref(), StageTarget(file) { job.ensureActive() }) { received = it }
                check(copy.completed && copy.sourceBytes == file.length() && (f.size == null || f.size == file.length()))
                copy.sourceDigest?.let { check(file.inputStream().sha() == it) }
                val reader = owned.open(file, f.kind == Kind.NEF) { job.ensureActive() }
                Triple(reader, reader?.region(0f, 0f, 1f, 1f)?.bitmap, Images.details(file))
            }
            region = result.first
            high = result.second
            reading = false
            details = (region?.let { "${it.width} × ${it.height}" } ?: "无可读取的预览，仅支持原片下载") + "\n" + result.third
            if (high != null) awaitCancellation() else load = false
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { details = "临时读取失败，保留缩略图"; load = false }
        finally {
            reading = false
            region = null
            high = null
            withContext(NonCancellable + Dispatchers.IO) { owned.close() }
        }
    }
    if (score) AlertDialog(onDismissRequest = { score = false }, title = { Text("评分") },
        text = {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                (1..5).forEach { n ->
                    TextButton({
                        scope.launch { app.database.ratings().save(rating.copy(stars = n)) }
                        score = false
                    }) { Text(if (n <= rating.stars) "★" else "☆") }
                }
            }
        }, confirmButton = { TextButton({
            scope.launch { app.database.ratings().save(rating.copy(stars = 0)) }
            score = false
        }) { Text("清除评分") } },
        dismissButton = { TextButton({ score = false }) { Text("返回") } })
    var more by remember(f.key) { mutableStateOf(false) }
    var deleting by remember(f.key) { mutableStateOf(false) }
    if (deleting && online && app.sessions.simulated) DeleteSheet(app, group, { deleting = false }) {
        deleting = false
        app.catalog.reload()
        close()
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("临时读取原件？") },
        text = { Text((f.size?.let { "约 %.1f MB".format(it / 1e6) } ?: "文件大小未知") + "，仅用于预览和 EXIF，不保存到相册。") },
        confirmButton = { TextButton({ confirm = false; load = true; info = true }) { Text("读取") } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    Column(Modifier.fillMaxSize().testTag("A03")) {
        if (controls) Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(close) { Text("返回") }
            Text("${pager.currentPage + 1} / ${groups.size}")
            Spacer(Modifier.weight(1f))
            Text(if (high == null) "缩略图" else if (f.kind == Kind.NEF) "内嵌预览" else "高清预览")
        }
        HorizontalPager(pager, Modifier.weight(1f), key = { groups[it].key }, userScrollEnabled = zoom.scale == 1f) { i ->
            val current = i == pager.currentPage
            val item = if (current) f else groups[i].cover
            key(item.key) {
                Photo(app, item, online, if (current) zoom else Zoom(), if (current) high else null, if (current) region else null,
                    { zoom = it }) { controls = !controls }
            }
        }
        if (controls) Column(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * .36f).dp).verticalScroll(rememberScrollState())) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                group.files.forEachIndexed { index, member ->
                    FilterChip(choice == index, { choice = index }, label = { Text(member.name) })
                }
            }
            if (reading) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("已读 %.1f MB".format(received / 1e6))
                TextButton({ load = false; details = "已取消读取" }) { Text("取消读取") }
            }
            if (f.fingerprint == null) Text("收藏与评分仅关联当前目录快照，重新连接后不自动继承",
                style = MaterialTheme.typography.labelSmall)
            if (info) Text("${f.directory} · ${f.stamp.ifEmpty { "—" }} · ${f.width ?: "—"} × ${f.height ?: "—"}\n$details")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (f.kind != Kind.VIDEO) {
                    TextButton({ scope.launch { app.database.ratings().save(rating.copy(favorite = !rating.favorite)) } }) {
                        Text(if (rating.favorite) "取消收藏" else "收藏")
                    }
                    TextButton({ score = true }) {
                        Text("${rating.stars} 星")
                    }
                    TextButton({ confirm = true }, enabled = online && !load) { Text("高清") }
                }
                TextButton({ info = !info }) { Text("信息") }
                TextButton({ download(Group(listOf(f))) }, enabled = online) { Text("下载") }
                Box {
                    TextButton({ more = true }, Modifier.testTag("A03.more")) { Text("更多") }
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        if (!app.sessions.simulated)
                            Text("当前连接无法可靠核对存储卡和文件身份，删除已禁用。", Modifier.width(236.dp).padding(12.dp))
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(if (app.sessions.simulated) "删除模拟文件…" else "从相机删除…") },
                            onClick = { more = false; deleting = true },
                            colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error),
                            enabled = app.sessions.simulated && online && !reading,
                            modifier = Modifier.testTag("A03.delete"))
                    }
                }
            }
        }
    }
}
