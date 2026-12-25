package local.z30.assistant.ui.shoot

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.*
import android.content.pm.PackageManager
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.time.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import local.z30.assistant.R
import local.z30.assistant.app.AppContainer
import local.z30.assistant.camera.SessionState
import local.z30.assistant.shoot.*

@Composable
internal fun Foreground(active: Boolean, stop: (String) -> Unit) {
    val view = LocalView.current
    val activity = generateSequence(LocalContext.current) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>().first()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(stop)
    DisposableEffect(lifecycle,view,active) {
        val previous = view.keepScreenOn
        if (active) view.keepScreenOn = true
        val observer = LifecycleEventObserver { _,event ->
            if (event == Lifecycle.Event.ON_STOP && !activity.isChangingConfigurations) latest("已退到后台")
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (active) view.keepScreenOn = previous
        }
    }
}

@Composable
fun AdvancedScreen(app: AppContainer, remote: Boolean, back: () -> Unit) {
    val vm: ShootModel = viewModel(factory = viewModelFactory { initializer { ShootModel(app,remote) } })
    val session by app.sessions.state.collectAsStateWithLifecycle()
    val device = (session as? SessionState.Ready)?.device
    val tool = vm.tool
    if (tool == Tool.Trail || tool == Tool.Movie) {
        LocalScreen(app,tool) { vm.tool = null }
        return
    }
    Foreground(vm.running,vm::stop)
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    if (vm.running && tool == Tool.Date) DisposableEffect(context) {
        val changed = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                vm.stop("时间或时区已改变，请重新确认")
            }
        }
        val filter = IntentFilter(Intent.ACTION_TIME_CHANGED).apply { addAction(Intent.ACTION_TIMEZONE_CHANGED) }
        androidx.core.content.ContextCompat.registerReceiver(context,changed,filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(changed) }
    }
    if (vm.running && tool == Tool.Sound) DisposableEffect(view) {
        var lost: kotlinx.coroutines.Job? = null
        val observer = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            lost?.cancel()
            if (!focused) lost = scope.launch {
                // A recreated window disposes the listener during rotation.
                delay(250)
                if (view.isAttachedToWindow && !view.hasWindowFocus()) vm.stop("窗口失去焦点，已关闭声控")
            }
        }
        val tree = view.viewTreeObserver
        tree.addOnWindowFocusChangeListener(observer)
        onDispose {
            lost?.cancel()
            if (tree.isAlive) tree.removeOnWindowFocusChangeListener(observer)
        }
    }
    fun exit() {
        if (tool == null) back()
        else if (vm.running) { vm.stop("已停止"); back() }
        else { vm.cancelPermission(); vm.tool = null; vm.result = ""; vm.error = "" }
    }
    BackHandler { exit() }
    val display = vm.running || vm.result.isNotEmpty()
    val tag = if (tool == null) "S01" else if (display) "S03" else "S02"
    Column(Modifier.fillMaxSize().testTag(tag).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ exit() }) { Text("返回") }
            Text(tool?.title ?: "高级拍摄", style = MaterialTheme.typography.titleLarge)
        }
        if (tool == null) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Tool.entries.forEach { item ->
                    if (item == Tool.Timer) {
                        Text("控制相机",style = MaterialTheme.typography.titleMedium)
                        if (device == null) TextButton(back) { Text("连接后可用 · 去连接") }
                    }
                    val local = item == Tool.Trail || item == Tool.Movie
                    if (item == Tool.Movie) Text("本地合成 · 使用本地 JPEG",style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(enabled = local || device != null) {
                        vm.tool = item
                        vm.seconds = "5"
                        vm.count = "10"
                        vm.date = LocalDateTime.now().withSecond(0).withNano(0).plusMinutes(5)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(if (local) R.drawable.ic_album else R.drawable.ic_camera),null,Modifier.size(24.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(item.title)
                            Text(item.hint,style = MaterialTheme.typography.bodySmall)
                        }
                        Text("›")
                    }
                }
            }
        } else if (display) {
            val p = vm.progress
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(device?.model ?: "相机已断开")
                Text(vm.result.ifEmpty { p.status },style = MaterialTheme.typography.headlineMedium)
                if (tool == Tool.Interval) Text("已处理 ${p.ok+p.failed+p.skipped} / ${vm.count} 个计划点")
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("已拍 ${p.ok}"); Text("跳过 ${p.skipped}"); Text("失败 ${p.failed}")
                }
                if (tool == Tool.Sound && vm.running) {
                    Meter(p)
                    if (app.sessions.simulated) Button({ app.audio.clap() }) { Text("模拟拍手") }
                }
            }
            Button({ if (vm.running) vm.stop("已停止") else vm.result = "" },Modifier.fillMaxWidth()) {
                Text(if (vm.running) "停止拍摄" else "返回配置")
            }
            vm.warning?.let { answer ->
                AlertDialog(onDismissRequest = { vm.stop("已取消") },title = { Text("间隔短于曝光时间，可能跳过计划点") },
                    confirmButton = { TextButton({ answer.complete(Unit) }) { Text("继续") } },
                    dismissButton = { TextButton({ vm.stop("已取消") }) { Text("取消") } })
            }
        } else Configure(vm,tool,device != null)
    }
}

@Composable private fun Meter(p: Progress) {
    Box(Modifier.fillMaxWidth().height(16.dp)) {
        LinearProgressIndicator(progress = { ((p.db+100)/100).toFloat().coerceIn(0f,1f) },modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxWidth(((p.threshold+100)/100).toFloat().coerceIn(0f,1f))) {
            Spacer(Modifier.align(Alignment.CenterEnd).size(3.dp,16.dp).background(MaterialTheme.colorScheme.error))
        }
    }
    Text("阈值 ${p.threshold.toInt()} dBFS · 冷却 3 秒 · 不保存录音")
}

@Composable private fun ColumnScope.Configure(vm: ShootModel, tool: Tool, connected: Boolean) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(vm.app.clock.wallMillis()) }
    if (tool == Tool.Date) LaunchedEffect(Unit) {
        while (true) { now = vm.app.clock.wallMillis(); delay(500) }
    }
    val review by vm.app.shots.review.collectAsStateWithLifecycle()
    val interval = tool == Tool.Interval
    val attempt = runCatching {
        val seconds = if (interval || tool == Tool.Timer) vm.seconds.toLong() else 5L
        Schedule(tool,seconds,if (interval) vm.count.toInt() else 1,vm.date).also {
            if (tool == Tool.Date) it.target(now)
        }
    }
    val plan = attempt.getOrNull()
    var pause by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (vm.pendingPermission != null) {
            if (granted) vm.permissionGranted = true
            else {
                vm.cancelPermission()
                vm.error = "麦克风未授权，其他工具仍可使用"
            }
        }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val focused = LocalWindowInfo.current.isWindowFocused
    val request = vm.pendingPermission
    LaunchedEffect(request,vm.permissionGranted,lifecycleState,focused,plan) {
        if (request != null && vm.permissionGranted && focused &&
            lifecycleState == Lifecycle.State.RESUMED && lifecycle.currentState == Lifecycle.State.RESUMED)
            vm.consumeGrant(request,plan)
    }
    fun start() {
        if (plan == null || vm.pendingPermission != null) return
        if (tool == Tool.Sound && !vm.app.sessions.simulated &&
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val d = (vm.app.sessions.state.value as? SessionState.Ready)?.device ?: return
            vm.pendingPermission = SoundRequest(d.epoch,plan)
            try { permission.launch(Manifest.permission.RECORD_AUDIO) }
            catch (_: RuntimeException) { vm.cancelPermission(); vm.error = "无法申请麦克风权限" }
        } else vm.start(plan)
    }
    if (pause) AlertDialog(onDismissRequest = { pause = false },
        title = { Text("当前文件完成后暂停传输？拍摄结束后继续") },
        confirmButton = { TextButton({ pause = false; start() }) { Text("继续") } },
        dismissButton = { TextButton({ pause = false }) { Text("取消") } })
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tool.hint)
        if (tool == Tool.Timer) Row {
            for (n in listOf(2,5,10)) TextButton({ vm.seconds = n.toString() }) { Text("$n 秒") }
        }
        if (tool == Tool.Timer || interval) {
            OutlinedTextField(vm.seconds,{ vm.seconds = it },Modifier.testTag("S02.seconds"),singleLine = true,
                label = { Text(if (interval) "间隔（秒）" else "自定义秒数") },keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            if (interval) OutlinedTextField(vm.count,{ vm.count = it },singleLine = true,
                label = { Text("计划点数") },keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            if (plan != null) Text(if (interval) "首张立即拍摄 · 预计跨度 ${plan.span/1000} 秒" else "${plan.seconds} 秒后拍摄一次")
        }
        if (tool == Tool.Date) {
            val d = vm.date
            TextButton({ DatePickerDialog(context,{ _,y,m,day -> vm.date = LocalDate.of(y,m+1,day).atTime(d.toLocalTime()) },
                d.year,d.monthValue-1,d.dayOfMonth).show() }) { Text(d.toLocalDate().toString()) }
            TextButton({ TimePickerDialog(context,{ _,h,m -> vm.date = d.withHour(h).withMinute(m) },
                d.hour,d.minute,true).show() }) { Text("${d.toLocalTime()} · ${ZoneId.systemDefault()}") }
            if (plan != null) Text("剩余 ${(plan.target(now)-now+999)/1000} 秒")
        }
        if (tool == Tool.Sound) {
            Text("仅检测音量，不做语音识别")
            Meter(Progress())
        }
        if (plan == null) Text(if (tool == Tool.Date) attempt.exceptionOrNull()?.message.orEmpty()
            else "请输入正整数，间隔和次数不能溢出",color = MaterialTheme.colorScheme.error)
        if (vm.error.isNotBlank()) Text(vm.error,color = MaterialTheme.colorScheme.error)
        if (review) TextButton({ vm.app.shots.acknowledge(); vm.error = "已核对上次拍摄" }) {
            Text("上次结果未知，我已核对相机")
        }
    }
    Text("请保持本页在前台")
    Button({ if (vm.pending) pause = true else start() },Modifier.fillMaxWidth(),
        enabled = connected && plan != null && vm.pendingPermission == null && !review) { Text(tool.action) }
}
