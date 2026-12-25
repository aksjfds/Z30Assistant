package local.z30.assistant.ui.edit

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.*
import kotlinx.coroutines.*
import local.z30.assistant.edit.*
import kotlin.math.*

@Composable internal fun StylesPanel(vm: EditModel) {
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::cube) }
    val r = vm.draft ?: vm.recipe
    val base = vm.base ?: return
    var rename by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    if (vm.tab == 5) {
        val tiny = remember(base) {
            val scale = min(1f,144f/max(base.width,base.height))
            Bitmap.createScaledBitmap(base,max(1,(base.width*scale).roundToInt()),
                max(1,(base.height*scale).roundToInt()),true)
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("","黑白","暖色","复古","导入 LUT")+vm.styleKeys,key = { "style:$it" }) { key ->
                    if (key == "导入 LUT") TextButton({
                        runCatching { chooser.launch(arrayOf("*/*")) }.onFailure { vm.message = "文件选择器不可用" }
                    },enabled = !vm.importing) { Text(if (vm.importing) "导入中" else key) }
                    else {
                        val params = vm.recipe.copy(style = key,strength = 100)
                        val preview by produceState<Bitmap?>(null,tiny,params) {
                            try { value = vm.preview(tiny,params).second }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { value = null }
                        }
                        val selected = r.style == key
                        Column(Modifier.width(86.dp).clickable { vm.tryStyle(key) }) {
                            Box(Modifier.size(72.dp).border(2.dp,if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)) {
                                preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize().padding(2.dp)) }
                                if (selected) Text("✓",color = MaterialTheme.colorScheme.primary)
                            }
                            Text(vm.styles.label(key).ifEmpty { "无" },maxLines = 1)
                        }
                    }
                }
            }
            if (r.style.isNotEmpty()) {
                Text("${vm.styles.label(r.style)} · 强度 ${r.strength}%")
                Slider(r.strength.toFloat(),{ vm.draft = vm.recipe.copy(strength = it.roundToInt()) },
                    modifier = Modifier.semantics {
                        contentDescription = "滤镜强度"
                        stateDescription = "${r.strength}%"
                    },valueRange = 0f..100f,onValueChangeFinished = { vm.draft?.let(vm::commit) })
            }
        }
    } else {
        Column {
            if (vm.draft != null) Row {
                Button({ vm.draft?.let(vm::commit) }) { Text("应用") }
                TextButton({ vm.draft = null }) { Text("取消") }
            } else TextButton({ text = ""; rename = ""; error = "" }) { Text("存为个人预设") }
            LazyColumn {
                items(vm.presets,key = { it }) { name ->
                    Row {
                        TextButton({
                            scope.launch {
                                try {
                                    val preset = withContext(Dispatchers.IO) { vm.styles.preset(name) }
                                    vm.tryStyle(preset.style,preset)
                                } catch (e: Exception) { vm.message = e.message ?: "无法预览预设" }
                            }
                        },Modifier.weight(1f)) { Text(name) }
                        TextButton({ text = name; rename = name; error = "" }) { Text("重命名") }
                    }
                }
            }
        }
    }
    rename?.let { previous ->
        AlertDialog(onDismissRequest = { rename = null },title = { Text("个人预设") },text = {
            OutlinedTextField(text,{ text = it },singleLine = true,label = { Text("预设名称") },
                supportingText = { Text(error) },isError = error.isNotBlank())
        },confirmButton = { TextButton({
            val recipe = vm.recipe
            val name = text.trim()
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val saved = if (previous.isEmpty()) recipe else vm.styles.preset(previous)
                        vm.styles.save(name,saved,previous.takeIf { it.isNotEmpty() })
                    }
                    vm.presets = vm.styles.names("p:")
                    rename = null
                } catch (e: Exception) { error = e.message ?: "保存失败" }
            }
        }) { Text("保存") } },dismissButton = { TextButton({ rename = null }) { Text("取消") } })
    }
}
