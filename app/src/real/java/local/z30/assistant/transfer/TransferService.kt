package local.z30.assistant.transfer

import android.app.*
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.net.Uri
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import local.z30.assistant.R
import local.z30.assistant.app.MainActivity
import local.z30.assistant.app.Z30Application

class TransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue get() = (application as Z30Application).container.transfers
    private var updates: Job? = null
    private fun notification(text: String, t: TransferTask? = null): Notification {
        fun addressed(intent: Intent, op: String): Intent {
            if (t == null) return intent
            return intent.setData(Uri.Builder().scheme("z30").authority("transfer")
                .appendPath(t.batchId).appendPath(t.taskId).appendPath(t.attempt.toString()).appendPath(op).build())
                .putExtra("batch", t.batchId).putExtra("task", t.taskId).putExtra("attempt", t.attempt)
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val intent = Intent(this, MainActivity::class.java).setAction("local.z30.assistant.TRANSFER")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(this, 1, addressed(intent, "open"), flags)
        val builder = NotificationCompat.Builder(this, "transfer").setSmallIcon(R.drawable.ic_transfer)
            .setContentTitle("Z30 · 传输").setContentText(text).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true)
        if (t != null && t.phase in setOf(Phase.Queued, Phase.Resolving, Phase.Copying, Phase.Verifying)) {
            fun action(op: String) = PendingIntent.getBroadcast(this, 2,
                addressed(Intent(this, TransferAction::class.java).setAction(op), op), flags)
            if (!t.pauseRequested) builder.addAction(0, "本文件完成后暂停", action("pause"))
            builder.addAction(0, "取消此项", action("cancel"))
        }
        return builder.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel("transfer", "文件传输", NotificationManager.IMPORTANCE_LOW))
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        try {
            ServiceCompat.startForeground(this, 30, notification("正在准备"), type)
        } catch (_: RuntimeException) {
            queue.foregroundOnly = true
            queue.message.value = "仅前台传输，请保持应用可见"
            queue.launch()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        queue.foregroundOnly = false
        updates?.cancel()
        updates = scope.launch {
            queue.tasks.combine(queue.progress) { rows, progress ->
                val current = QueuePolicy.notificationTask(rows)
                current to progress
            }.collect { (t, progress) ->
                if (t == null) return@collect
                val count = progress?.takeIf { it.first == t.taskId }?.second
                val bytes = if (count != null && count > 0) " · %.1f MB".format(count / 1e6) else ""
                val granted = Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                if (QueuePolicy.canNotify(Build.VERSION.SDK_INT,granted)) {
                    try { manager.notify(30, notification(t.filename() + " · " + t.phase.label + bytes, t)) }
                    catch (_: SecurityException) { queue.message.value = "通知授权已变更，请在传输页查看进度" }
                }
            }
        }
        scope.launch {
            try { queue.drain() }
            finally { stopSelfResult(startId) }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}

class TransferAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf("pause", "cancel")) return
        val target = TaskAddress(intent.getStringExtra("batch") ?: return,
            intent.getStringExtra("task") ?: return, intent.getIntExtra("attempt", -1))
        val app = (context.applicationContext as Z30Application).container
        val pending = goAsync()
        app.scope.launch {
            try { app.transfers.notification(target, intent.action == "pause") }
            finally { pending.finish() }
        }
    }
}
