package local.z30.assistant.ui.camera

import android.content.Context
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import local.z30.assistant.app.AppContainer
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.catalog.*
import local.z30.assistant.transfer.Phase

class CameraPresets(context: Context) {
    private val prefs = context.getSharedPreferences("camera_presets_v1", Context.MODE_PRIVATE)
    fun read(): Map<String, Map<Dial, CameraValue>> = prefs.all.mapNotNull { (key, data) ->
        val values = (data as? Set<*>)?.mapNotNull {
            val fields = it.toString().split(':')
            runCatching {
                Dial.valueOf(fields[0]) to CameraValue(fields[1].toUShort(), fields[2].toLong())
            }.getOrNull()
        }?.toMap().orEmpty()
        if (values.isEmpty()) null else key to values
    }.toMap()
    fun save(name: String, values: Map<Dial,CameraValue>) {
        require(name.trim().length in 1..32 && values.isNotEmpty())
        prefs.edit().putStringSet(name.trim(), values.map { (dial,v) ->
            "${dial.name}:${v.dataType}:${v.raw}"
        }.toSet()).apply()
    }
}

class RemoteModel(private val app: AppContainer) : ViewModel() {
    private val sessions = app.sessions
    private val queue = app.transfers
    private val shots = app.shots
    var device by mutableStateOf<DeviceCaps?>(null)
        private set
    var caps by mutableStateOf(ControlCaps())
    var descriptors by mutableStateOf<Map<Dial,PropertyDescriptor>>(emptyMap())
    var busy by mutableStateOf(false)
    var waiting by mutableStateOf(false)
    var message by mutableStateOf("")
    var review by mutableStateOf(emptyList<MediaEntry>())
    var uncertain by mutableStateOf(shots.needsReview)
    var autofocus by mutableStateOf(true)
    var entered by mutableStateOf(false)
    var held by mutableStateOf(false)
    private var dirty = false
    private var operation: Job? = null
    private val reservation = Any()
    private var reserved = false
    val pending get() = queue.running.value || queue.tasks.value.any { it.phase == Phase.Queued && !it.pauseRequested }

    init {
        viewModelScope.launch { shots.review.collect { uncertain = it } }
        viewModelScope.launch {
            sessions.events.collect { event ->
                if (event.epoch == device?.epoch && event.code.toInt() == 0x4006) {
                    descriptors = emptyMap()
                    app.remoteSummary.value = null
                    if (busy) dirty = true else refresh()
                }
            }
        }
        viewModelScope.launch {
            sessions.state.collect { state ->
                val d = device ?: return@collect
                if ((state as? SessionState.Ready)?.device?.epoch != d.epoch) {
                    device = null
                    descriptors = emptyMap()
                    review = emptyList()
                    message = "相机会话已变化，请返回重新进入遥控"
                }
            }
        }
    }

    private fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        operation = viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                descriptors = emptyMap()
                message = if (shots.needsReview) "结果未知，请检查机身" else "操作未完成，请核对机身状态后刷新"
            } finally {
                busy = false
                waiting = false
                uncertain = shots.needsReview
                if (dirty && device != null && isActive) { dirty = false; refresh() }
            }
        }
    }

    fun enter() {
        if (entered) return
        entered = true
        held = pending
        perform {
            waiting = true
            reserved = true
            queue.reserveRemote(reservation)
            waiting = false
            try {
                val initial = (sessions.state.value as? SessionState.Ready)?.device
                    ?: error("Disconnected")
                val current = if (initial.backend == Backend.Mtp) sessions.switchUsb(initial.epoch) else initial
                if (current.backend == Backend.Mtp) {
                    message = "USB 控制不可用，已恢复只读连接"
                    return@perform
                }
                device = current
                read(current)
            } finally {
                if (device == null) leave(true)
            }
        }
    }
    fun leave(resume: Boolean) {
        if (waiting) operation?.cancel()
        if (reserved) {
            reserved = false
            if (!queue.releaseRemote(reservation)) return
            if (held && resume) app.runTransfers()
            else if (held) app.scope.launch {
                queue.tasks.value.filter { it.phase == Phase.Queued && !it.pauseRequested }
                    .map { it.batchId }.distinct().forEach { queue.pause(it,true) }
            }
        }
    }
    override fun onCleared() { leave(false) }

    private suspend fun read(d: DeviceCaps) {
        val (commands, props) = sessions.remote(d.epoch) { controls() to properties() }
        app.remoteSummary.value = d.epoch to props
        caps = commands
        descriptors = props.mapNotNull { desc ->
            Dial.entries.find { it.id == desc.id }?.let { it to desc }
        }.toMap()
    }
    fun refresh() = perform { device?.let { read(it) } }
    fun apply(values: Map<Dial, CameraValue>, skipped: Set<Dial> = emptySet()) = perform {
        val d = device ?: return@perform
        app.remoteSummary.value = null
        val results = sessions.remote(d.epoch) { applyDials(values) }
        val report = results + skipped.associateWith { WriteResult.Failed(CameraError.Unsupported) }
        message = report.entries.joinToString("\n") { (dial, result) ->
            dial.label + " · " + when (result) {
                is WriteResult.Applied -> "已应用 " + dial.display(result.actual)
                is WriteResult.Mismatch -> "请求 " + dial.display(result.expected) + "，实际 " + dial.display(result.actual)
                is WriteResult.Failed -> if (result.error == CameraError.Unsupported) "跳过，机身条件已变" else "未确认写入"
            }
        }
        read(d)
    }
    fun focus() = perform {
        val d = device ?: return@perform
        if (!caps.focus) return@perform
        message = when (val r = sessions.remote(d.epoch) { this.autofocus() }) {
            CommandResult.Accepted -> "对焦指令已接收"
            is CommandResult.Rejected -> if (r.code.toInt() == 0xa002) "未合焦" else "机身拒绝对焦"
            CommandResult.UnknownOutcome -> "无法确认对焦结果"
        }
    }
    fun acknowledge() {
        shots.acknowledge()
        uncertain = shots.needsReview
        if (!uncertain) message = "已核对机身"
    }
    fun shoot() = perform {
        val d = device ?: return@perform
        if (uncertain || !caps.shutter) return@perform
        review = emptyList()
        message = "等待相机"
        val result = shots.shoot(d.epoch, autofocus) { message = "正在写卡" }
        val refs = when (result) {
            is CaptureResult.Confirmed -> result.files
            is CaptureResult.Ambiguous -> result.candidates
            else -> emptySet()
        }
        message = when (result) {
            is CaptureResult.Confirmed -> "已确认拍摄"
            is CaptureResult.Ambiguous -> "发现多组新文件，请核对机身"
            is CaptureResult.Rejected -> if (result.code.toInt() == 0xa002) "未合焦" else "拍摄被拒绝 · ${result.code.toString(16)}"
            CaptureResult.UnknownOutcome -> "结果未知，请检查机身"
        }
        if (refs.isNotEmpty()) {
            app.catalog.reload()
            review = refs.mapNotNull { ref ->
                runCatching { MediaEntry.from(d.identityDigest,sessions.info(ref)) }.getOrNull()
            }
            if (review.isEmpty()) message += "，预览不可用"
        }
    }
}
