package local.z30.assistant.app

import local.z30.assistant.shoot.AudioInput
import local.z30.assistant.transfer.*
import android.content.Context

object PlatformBindings {
    fun audio(context: Context): AudioInput = local.z30.assistant.shoot.Microphone(context)
    fun runTransfers(context: Context, queue: QueueRunner) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(
            android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            queue.message.value = "通知未授权，仍可在传输页查看进度和暂停任务"
        try {
            androidx.core.content.ContextCompat.startForegroundService(context,
                android.content.Intent(context, TransferService::class.java))
        } catch (_: RuntimeException) {
            queue.foregroundOnly = true
            queue.message.value = "系统未允许后台传输，请保持应用在前台"
            queue.launch()
        }
    }
}
