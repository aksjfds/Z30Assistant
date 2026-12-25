package local.z30.assistant.ui.camera

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import local.z30.assistant.R
import local.z30.assistant.camera.ConnectStep
import local.z30.assistant.camera.SessionState
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import local.z30.assistant.ui.components.*

private fun failureText(error: CameraError) = when (error) {
    CameraError.PermissionDenied -> "访问权限未授予，请重新授权"
    CameraError.NoDevice -> "未检测到 Z30，请检查数据线与 OTG"
    CameraError.NoNetwork -> "请选择一个相机 Wi-Fi 热点后重试"
    CameraError.NeedsGateway -> "未找到网关，请输入相机的局域网 IPv4 地址"
    CameraError.InvalidAddress -> "请输入当前 Wi-Fi 子网内有效的私有 IPv4 地址"
    CameraError.WrongTarget -> "设备型号或连接方式不匹配"
    CameraError.IdentityChanged -> "无法确认是原相机，请核对设备后手动连接"
    CameraError.AccessDenied, CameraError.Busy -> "相机拒绝访问或正忙，请检查授权并关闭其他相机应用"
    CameraError.Timeout -> "连接超时，请检查相机和网络"
    CameraError.InvalidFrame -> "相机响应格式异常，已停止读取"
    CameraError.Unsupported -> "当前连接方式无法读取文件，请尝试其他方式"
    else -> "连接中断，请检查相机后重试"
}

@Composable
internal fun ConnectionStatus(session: SessionState, stop: () -> Unit) {
    when (session) {
        is SessionState.Unavailable -> Text(failureText(session.error) + " · " + session.step,
            color = MaterialTheme.colorScheme.error)
        is SessionState.Opening, is SessionState.Retrying -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(if (session is SessionState.Retrying) "正在重连 ${session.attempt}/3" else "正在建立只读连接")
            PrimaryAction("停止", "connection.stop", stop)
        }
        else -> Unit
    }
}

@Composable
fun ConnectedScreen(device: DeviceCaps, browse: () -> Unit = {}, remote: () -> Unit = {}, summary: String = "", tools: () -> Unit = {}, disconnect: () -> Unit) {
    PageScaffold("C03", stringResource(R.string.camera)) {
        Text(device.model, style = MaterialTheme.typography.headlineMedium)
        if (device.recognized && device.backend != Backend.Simulated) Text("已识别上次连接的相机")
        Text(when (device.backend) {
            Backend.Mtp -> "USB · MTP"
            Backend.UsbPtp -> "USB · PTP"
            Backend.PtpIp -> "Wi-Fi · PTP/IP"
            Backend.Simulated -> "本地样本"
        } + if (device.backend == Backend.Mtp) "  /  只读" else "  /  已连接")
        device.fallbackReason?.let { Text("已切换到备用只读方式 · $it") }
        if (device.storage.isNotEmpty()) {
            val readable = device.availability(Capability.ListFiles).status
            Text(if (readable == Support.Verified) "已读取存储卡目录" else "目录读取能力待确认")
        }
        Text("电量  " + (device.batteryPercent?.let { "$it%" } ?: "不可用"))
        if (device.storage.isEmpty()) Text("未插存储卡")
        device.storage.forEachIndexed { index, store ->
            val free = store.free?.let { "%.1f GiB".format(it / 1073741824.0) } ?: "不可用"
            Text("存储卡 ${index + 1}  ·  可用 $free")
        }
        if (device.storage.isNotEmpty()) PrimaryAction("浏览相册", "C03.browse", browse)
        if (device.backend == Backend.Mtp) Text("进入遥控后读取拍摄参数")
        if (summary.isNotBlank()) Text(summary)
        TextButton(tools) { Text("高级拍摄") }
        TextButton(remote, Modifier.testTag("C03.remote")) { Text("遥控拍摄") }
        PrimaryAction("断开连接", "C03.disconnect", disconnect)
    }
}

@Composable
fun GuideScreen(guide: Guide, session: SessionState, vm: CameraViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val step by vm.steps.collectAsStateWithLifecycle(initialValue = ConnectStep.Session)
    val devices by vm.devices.collectAsStateWithLifecycle()
    var address by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable { mutableStateOf(false) }
    val busy = session is SessionState.Opening || session is SessionState.Retrying
    val exit = { if (busy) vm.disconnect(); onBack() }
    BackHandler { exit() }
    LaunchedEffect(guide) { if (guide == Guide.Usb) vm.refreshUsb() }
    LaunchedEffect(session) {
        if (session is SessionState.Ready) onBack()
        if (session is SessionState.Unavailable &&
            session.error in setOf(CameraError.NeedsGateway, CameraError.InvalidAddress)) manual = true
    }
    PageScaffold("C02", stringResource(guide.title)) {
        TextButton(onClick = exit, modifier = Modifier.testTag("C02.back")) { Text(stringResource(R.string.back)) }
        Text(stringResource(guide.steps))
        if (session is SessionState.Opening) {
            Text(when (step) {
                ConnectStep.UsbPermission -> "正在检查 USB 授权"
                ConnectStep.Mtp -> "✓ USB 已授权，正在用 MTP 读取机型"
                ConnectStep.UsbPtp -> "正在用 USB PTP 探测只读能力"
                ConnectStep.WifiNetwork -> "正在检查相机网络"
                ConnectStep.Command -> "✓ 网络已选定，正在建立命令连接"
                ConnectStep.Events -> "✓ 命令连接已确认，正在建立事件连接"
                ConnectStep.Session -> "正在打开相机会话"
                ConnectStep.Storage -> "✓ 已识别机身，正在读取存储卡"
            })
        }
        ConnectionStatus(session, vm::disconnect)
        if (!busy && session !is SessionState.Ready) {
            if (guide == Guide.Usb) {
                if (devices.isEmpty()) Text("未检测到 Z30，请检查数据线是否支持传输")
                devices.forEach { item ->
                    val label = if (session is SessionState.Unavailable && session.error == CameraError.PermissionDenied)
                        "重新授权" else "允许访问 USB"
                    PrimaryAction("$label · ${item.label}", "C02.usb.${item.id}") {
                        vm.connect(Target.UsbRead(item.id))
                    }
                }
                TextButton(onClick = vm::refreshUsb) { Text("重新检测") }
            } else {
                val settings = Intent(Settings.ACTION_WIFI_SETTINGS)
                TextButton(onClick = { context.startActivity(settings) },
                    enabled = settings.resolveActivity(context.packageManager) != null) {
                    Text("打开手机 Wi-Fi 设置")
                }
                if (manual) {
                    OutlinedTextField(value = address, onValueChange = { address = it.take(15) },
                        label = { Text("相机 IPv4 地址") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                } else if (session is SessionState.Unavailable) {
                    TextButton(onClick = { manual = true }) { Text("手动指定相机地址") }
                }
                PrimaryAction("已连接，检查相机", "C02.wifi") { vm.connect(Target.WifiEndpoint(address.trim())) }
            }
        }
        if (busy) TextButton(onClick = exit) { Text("取消并返回") }
    }
}
