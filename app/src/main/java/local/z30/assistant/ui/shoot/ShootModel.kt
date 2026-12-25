package local.z30.assistant.ui.shoot

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import local.z30.assistant.app.AppContainer
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.shoot.*
import local.z30.assistant.transfer.Phase
import java.time.*

class ShootModel(val app: AppContainer, private val remote: Boolean) : ViewModel() {
    var tool by mutableStateOf<Tool?>(null)
    var seconds by mutableStateOf("5")
    var count by mutableStateOf("10")
    var date by mutableStateOf(LocalDateTime.now().withSecond(0).withNano(0).plusMinutes(5))
    var error by mutableStateOf("")
    var progress by mutableStateOf(Progress())
    var result by mutableStateOf("")
    var running by mutableStateOf(false)
    var warning by mutableStateOf<CompletableDeferred<Unit>?>(null)
    var pendingPermission by mutableStateOf<SoundRequest?>(null)
    var permissionGranted by mutableStateOf(false)

    fun cancelPermission() {
        pendingPermission = null
        permissionGranted = false
    }

    fun consumeGrant(request: SoundRequest, configured: Schedule?) {
        if (pendingPermission !== request || !permissionGranted) return
        cancelPermission()
        val current = (app.sessions.state.value as? SessionState.Ready)?.device?.epoch
        if (!request.matches(current,configured,tool) || app.shots.needsReview) {
            error = "相机会话或设置已变化，请核对后重新启动声控"
            return
        }
        start(request.plan,request.epoch)
    }
    private var operation: Job? = null
    private val queue get() = app.transfers
    val pending get() = !remote && (queue.running.value || queue.tasks.value.any {
        it.phase == Phase.Queued && !it.pauseRequested
    })
    fun stop(reason: String) {
        cancelPermission()
        operation?.cancel(CancellationException(reason))
    }
    fun start(plan: Schedule, expected: java.util.UUID? = null) {
        if (running) return
        val initial = (app.sessions.state.value as? SessionState.Ready)?.device
            ?: return run { error = "请先连接相机" }
        if (expected != null && initial.epoch != expected)
            return run { error = "相机会话已变化，请重新启动声控" }
        running = true
        error = ""
        result = ""
        progress = Progress()
        val resume = pending
        val reservation = Any()
        operation = viewModelScope.launch {
            try {
                if (!remote) {
                    progress = Progress("等待当前传输完成")
                    queue.reserveRemote(reservation)
                }
                val d = if (initial.backend == Backend.Mtp) app.sessions.switchUsb(initial.epoch) else initial
                check(d.backend != Backend.Mtp) { "USB 控制不可用，已恢复只读连接" }
                check(d.storage.any { it.writable && it.free != 0L }) { "请检查存储卡和剩余容量" }
                val parent = currentCoroutineContext().job
                val watcher = launch {
                    app.sessions.state.first { (it as? SessionState.Ready)?.device?.epoch != d.epoch }
                    parent.cancel(CancellationException("相机已断开或切换"))
                }
                try {
                    val exposure = app.sessions.remote(d.epoch) {
                        check(controls().shutter) { "相机不支持遥控快门" }
                        properties().find { it.id == Dial.SHUTTER.id }?.current?.takeIf(Dial.SHUTTER::known)?.raw
                    }
                    if (plan.tool == Tool.Interval && exposure != null && plan.step < (exposure+9)/10) {
                        val answer = CompletableDeferred<Unit>()
                        warning = answer
                        answer.await()
                        warning = null
                    }
                    app.program.run(plan, { progress = it }) {
                        when (app.shots.shoot(d.epoch,false)) {
                            is CaptureResult.Confirmed -> app.catalog.reload()
                            is CaptureResult.Rejected -> kotlin.error("相机拒绝拍摄，请检查机身状态")
                            else -> kotlin.error("拍摄结果未知，请核对相机存储卡")
                        }
                    }
                } finally { watcher.cancel() }
                result = "拍摄完成"
            } catch (e: CancellationException) {
                result = e.message ?: "已停止"
                throw e
            } catch (_: SecurityException) {
                result = "麦克风权限不可用"
            } catch (_: CameraException) {
                result = "相机忙、连接异常或存储卡不可用，已停止"
            } catch (e: Exception) {
                result = e.message ?: "拍摄中断"
            } finally {
                if (app.shots.needsReview) result += " · 已停止后续拍摄，当前曝光可能仍会完成"
                warning = null
                if (!remote && queue.releaseRemote(reservation)) {
                    if (resume && queue.visible && !result.startsWith("已退到后台") && app.sessions.state.value is SessionState.Ready)
                        app.runTransfers()
                }
                running = false
            }
        }
    }
}
