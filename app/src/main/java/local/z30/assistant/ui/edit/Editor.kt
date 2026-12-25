package local.z30.assistant.ui.edit

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import local.z30.assistant.edit.*

@Composable internal fun Confirm(title: String,action: String,cancel: String = "取消",dismiss: () -> Unit,yes: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss,title = { Text(title) },
        confirmButton = { TextButton(yes) { Text(action) } },
        dismissButton = { TextButton(dismiss) { Text(cancel) } })
}

@Composable fun Editor(vm: EditModel,export: () -> Unit,leave: () -> Unit) {
    val bmp = vm.base ?: return
    var dialog by rememberSaveable { mutableStateOf("") }
    val crop = vm.tab == 4
    fun exit() {
        if (crop) { vm.draft = null; vm.tab = 0 }
        else if (vm.recipe != vm.saved || vm.draft != null) dialog = "exit"
        else { leave(); vm.clear() }
    }
    BackHandler { exit() }
    if (dialog == "exit") Confirm("放弃未导出的修改？","放弃修改","继续编辑",{ dialog = "" }) {
        leave(); vm.clear()
    }
    if (dialog == "reset") Confirm("全部重置？","重置",dismiss = { dialog = "" }) {
        dialog = ""; vm.commit(EditRecipe())
    }
    if (crop) {
        CropPanel(vm,bmp) { exit() }
        return
    }
    val r = vm.draft ?: vm.recipe
    var frames by remember(bmp) { mutableStateOf(bmp to bmp) }
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(r,bmp) {
        val time = launch { delay(300); slow = true }
        try { frames = vm.preview(bmp,r) }
        catch (e: CancellationException) { throw e }
        catch (_: OutOfMemoryError) { vm.message = "预览内存不足" }
        catch (e: Exception) { vm.message = e.message ?: "预览失败" }
        finally { time.cancel(); slow = false }
    }
    val focus = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focus,vm.tab) { vm.original = false }
    DisposableEffect(Unit) { onDispose { vm.original = false } }
    Column(Modifier.fillMaxSize().testTag("E02").padding(horizontal = 10.dp)) {
        EditorHeader(vm.sample?.name.orEmpty(),vm.canUndo,vm.draft == null && !vm.importing,
            { exit() },vm::undo,{ dialog = "reset" },{ vm.prepare(false); export() })
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().background(Color(0xff222325))) {
            ZoomPhoto(if (vm.original) frames.first else frames.second,vm.draft == null)
            Text(if (vm.original) "原图" else if (slow) "更新预览" else
                "预览 ${maxOf(frames.second.width,frames.second.height)} px",Modifier.padding(6.dp))
            val originalLabel = if (vm.original) "返回效果图" else "切换原图"
            Text("按住原图",Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(alpha = .7f))
                .testTag("E02.original").semantics {
                    onClick(originalLabel) { vm.original = !vm.original; true }
                }.pointerInput(vm.tab) {
                    detectTapGestures(onPress = {
                        vm.original = true
                        try { tryAwaitRelease() } finally { vm.original = false }
                    })
                }.padding(16.dp))
        }
        if (vm.message.isNotEmpty()) Text(vm.message,Modifier.clickable { vm.message = "" },
            maxLines = 2,color = MaterialTheme.colorScheme.error)
        val labels = listOf("基本","色彩","HSL","曲线","裁剪","风格","预设")
        val list = rememberLazyListState()
        LaunchedEffect(vm.tab) { list.animateScrollToItem(vm.tab) }
        LazyRow(Modifier.height(56.dp).testTag("E02.tools"),state = list) {
            itemsIndexed(labels) { i,label ->
                val changed = when (i) {
                    0 -> r.values.take(6).any { it != 0 }
                    1 -> r.values.slice(6..7).any { it != 0 }
                    2 -> r.values.drop(8).any { it != 0 }
                    3 -> r.curves.any { it != diagonal }
                    4 -> r.geometry != Geometry()
                    5 -> r.style.isNotEmpty()
                    else -> false
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton({
                        vm.draft = null
                        vm.original = false
                        vm.tab = i
                        if (i == 4) vm.draft = vm.recipe
                    },Modifier.semantics { stateDescription = if (changed) "已修改" else "未修改" }) {
                        Text(label+if (changed) " •" else "")
                    }
                    if (vm.tab == i) Spacer(Modifier.size(46.dp,2.dp).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
        val short = LocalConfiguration.current.screenHeightDp < 560
        Box(Modifier.fillMaxWidth().height(if (short) 138.dp else if (vm.tab == 3) 296.dp else 224.dp)
            .testTag(if (vm.tab < 4) "E03" else "E05")) {
            when (vm.tab) {
                3 -> Curves(vm)
                5,6 -> StylesPanel(vm)
                else -> Controls(vm)
            }
        }
    }
}

@Composable internal fun EditorHeader(name: String,canUndo: Boolean,canExport: Boolean,
    back: () -> Unit,undo: () -> Unit,reset: () -> Unit,export: () -> Unit) {
    val compact = LocalConfiguration.current.screenWidthDp < 380
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.heightIn(min = 56.dp),verticalAlignment = Alignment.CenterVertically) {
        TextButton(back,contentPadding = PaddingValues(0.dp),modifier = Modifier.width(48.dp)) { Text("返回") }
        Text(name,Modifier.weight(1f),maxLines = 1,overflow = TextOverflow.Ellipsis)
        TextButton(undo,enabled = canUndo) { Text("撤销") }
        if (compact) Box {
            TextButton({ menu = true },modifier = Modifier.width(48.dp)) { Text("⋯") }
            DropdownMenu(expanded = menu,onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("全部重置") },onClick = { menu = false; reset() })
            }
        } else TextButton(reset) { Text("重置") }
        Button(export,enabled = canExport) { Text("导出") }
    }
}

@Composable internal fun ZoomPhoto(bitmap: Bitmap,enabled: Boolean) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Image(bitmap.asImageBitmap(),"调色预览",Modifier.fillMaxSize()
        .pointerInput(enabled) {
            if (enabled) detectTransformGestures { _,pan,scale,_ ->
                zoom = (zoom*scale).coerceIn(1f,8f)
                val x = size.width*(zoom-1)/2
                val y = size.height*(zoom-1)/2
                offset = Offset((offset.x+pan.x).coerceIn(-x,x),(offset.y+pan.y).coerceIn(-y,y))
            }
        }.pointerInput(enabled) {
            if (enabled) detectTapGestures(onDoubleTap = { zoom = if (zoom == 1f) 2f else 1f; offset = Offset.Zero })
        }.graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = offset.x; translationY = offset.y })
}
