package local.z30.assistant.ui.edit

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import local.z30.assistant.edit.*
import kotlin.math.*

@Composable internal fun Numeric(title: String,value: Int,range: IntRange,ev: Boolean = false,
                                 close: () -> Unit,accept: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf(if (ev) (value/10.0).toString() else value.toString()) }
    val valid = if (ev) text.toBigDecimalOrNull()?.let { runCatching { it.movePointRight(1).intValueExact() }.getOrNull() }
        else text.toIntOrNull()
    val n = valid?.takeIf { it in range }
    fun save() { if (n != null) { accept(n); close() } }
    AlertDialog(onDismissRequest = close,title = { Text(title) },text = {
        OutlinedTextField(text,{ text = it },singleLine = true,isError = n == null,
            supportingText = { Text(if (ev) "−3.0 至 +3.0 EV，步长 0.1" else "${range.first} 至 ${range.last}") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text,imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }))
    },confirmButton = { TextButton({ save() },enabled = n != null) { Text("应用") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}

@Composable internal fun Controls(vm: EditModel) {
    val tab = vm.tab
    var zone by rememberSaveable { mutableIntStateOf(0) }
    var choice by rememberSaveable(tab) { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf(false) }
    val names = when (tab) {
        0 -> listOf("曝光","亮度","对比度","饱和度","高光","阴影")
        1 -> listOf("色温","色调")
        else -> listOf("色相","饱和度","明度")
    }
    val start = when (tab) { 0 -> 0; 1 -> 6; else -> 8+zone*3 }
    val i = start+choice
    val limit = EditRecipe.limit(i)
    val n = (vm.draft ?: vm.recipe).values[i]
    fun set(value: Int) { vm.commit(vm.recipe.value(i,value.coerceIn(-limit,limit))) }
    if (dialog) Numeric(names[choice],n,-limit..limit,i == 0,{ dialog = false }) { set(it) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        if (tab == 2) Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf("红","橙","黄绿","绿","青","蓝","紫","玫红").forEachIndexed { j,title ->
                TextButton({ zone = j },Modifier.border(if (j == zone) 2.dp else 0.dp,
                    if (j == zone) Color.White else Color.Transparent)) {
                    Box(Modifier.size(14.dp).background(Color.hsv(j*45f,1f,1f)))
                    Text(title+if (j == zone) "✓" else "")
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            names.forEachIndexed { j,name ->
                TextButton({ choice = j }) { Text(name,color = if (choice == j) MaterialTheme.colorScheme.primary else Color.White) }
            }
        }
        val number = (if (n > 0) "+" else "")+if (i == 0) "${n/10.0} EV" else n.toString()
        Text("${names[choice]}  $number",Modifier.align(Alignment.CenterHorizontally)
            .heightIn(min = 48.dp).semantics { onClick("输入数值") { dialog = true; true } }
            .pointerInput(i) { detectTapGestures(onTap = { dialog = true },onDoubleTap = { set(0) }) }.padding(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ set(n-1) }) { Text(when (i) { 6 -> "冷 −"; 7 -> "绿 −"; else -> "−" }) }
            Box(Modifier.weight(1f),contentAlignment = Alignment.Center) {
                if (tab == 1) {
                    val colors = if (i == 6) listOf(Color(0xff4f94ff),Color(0xffffad49))
                        else listOf(Color(0xff42c475),Color(0xffed66c5))
                    Spacer(Modifier.fillMaxWidth().height(10.dp).background(Brush.horizontalGradient(colors)))
                }
                Slider(n.toFloat(),{ vm.draft = vm.recipe.value(i,it.roundToInt()) },
                    Modifier.fillMaxWidth().testTag("E03.slider").semantics {
                        contentDescription = names[choice]
                        stateDescription = number
                    },valueRange = -limit.toFloat()..limit.toFloat(),
                    colors = if (tab == 1) SliderDefaults.colors(activeTrackColor = Color.Transparent,
                        inactiveTrackColor = Color.Transparent) else SliderDefaults.colors(),
                    onValueChangeFinished = { vm.draft?.let(vm::commit) })
            }
            TextButton({ set(n+1) }) { Text(when (i) { 6 -> "+ 暖"; 7 -> "+ 洋红"; else -> "+" }) }
        }
        Row {
            TextButton({ set(0) }) { Text("重置此项") }
            if (tab == 2) TextButton({
                vm.commit(vm.recipe.value(start,0).value(start+1,0).value(start+2,0))
            }) { Text("重置本色") }
        }
    }
}

@Composable internal fun Curves(vm: EditModel) {
    var channel by rememberSaveable { mutableIntStateOf(0) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf("") }
    val points = (vm.draft ?: vm.recipe).curves[channel]
    val selected = index.coerceIn(points.indices)
    val point = points[selected]
    val inner = selected > 0 && selected < points.lastIndex
    fun move(x: Int,y: Int) {
        val list = (vm.draft ?: vm.recipe).curves[channel].toMutableList()
        val i = index.coerceIn(list.indices)
        val fixed = if (i == 0 || i == list.lastIndex) list[i].x else x.coerceIn(list[i-1].x+1,list[i+1].x-1)
        list[i] = Point(fixed,y.coerceIn(0,255))
        vm.draft = vm.recipe.curve(channel,list)
    }
    if (dialog.isNotEmpty()) {
        val x = dialog == "输入" && inner
        Numeric(dialog,if (x) point.x else point.y,if (x) (points[selected-1].x+1)..(points[selected+1].x-1)
            else 0..255,close = { dialog = "" }) {
            if (x) move(it,point.y) else move(point.x,it)
            vm.draft?.let(vm::commit)
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),horizontalAlignment = Alignment.CenterHorizontally) {
        Row {
            listOf("总","R","G","B").forEachIndexed { i,label ->
                TextButton({ channel = i; index = 0 }) { Text(if (i == channel) "✓ $label" else label) }
            }
        }
        Canvas(Modifier.size(184.dp).background(Color.DarkGray).pointerInput(channel) {
            fun xy(pos: Offset) = Point((pos.x*255/size.width).roundToInt().coerceIn(0,255),
                (255-pos.y*255/size.height).roundToInt().coerceIn(0,255))
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val p = xy(down.position)
                val list = vm.recipe.curves[channel]
                val nearest = list.indices.minBy { abs(p.x-list[it].x)+abs(p.y-list[it].y) }
                if (abs(p.x-list[nearest].x)+abs(p.y-list[nearest].y) < 20) index = nearest
                else if (list.any { it.x == p.x }) index = list.indexOfFirst { it.x == p.x }
                else {
                    val added = (list+p).sortedBy { it.x }
                    index = added.indexOf(p)
                    vm.draft = vm.recipe.curve(channel,added)
                }
                val completed = drag(down.id) {
                    it.consume()
                    val target = xy(it.position)
                    move(target.x,target.y)
                }
                if (completed) vm.draft?.let(vm::commit) else vm.draft = null
            }
        }) {
            for (i in 0..4) {
                val x = size.width*i/4
                drawLine(Color.Gray,Offset(x,0f),Offset(x,size.height))
                drawLine(Color.Gray,Offset(0f,x),Offset(size.width,x))
            }
            fun at(p: Point) = Offset(size.width*p.x/255,size.height*(255-p.y)/255)
            points.zipWithNext().forEach { (a,b) -> drawLine(Color.White,at(a),at(b),3f) }
            points.forEachIndexed { i,p -> drawCircle(if (i == selected) Color.Yellow else Color.White,6.dp.toPx(),at(p)) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton({ dialog = "输入" },enabled = inner) { Text("输入 ${point.x}") }
            TextButton({ dialog = "输出" }) { Text("输出 ${point.y}") }
            TextButton({ vm.commit(vm.recipe.curve(channel,points-point)); index = 0 },enabled = inner) { Text("删除") }
            TextButton({ vm.commit(vm.recipe.curve(channel,diagonal)); index = 0 }) { Text("重置通道") }
        }
    }
}
