package local.z30.assistant.transfer

import local.z30.assistant.catalog.MediaEntry
import local.z30.assistant.camera.model.CameraError
import local.z30.assistant.camera.model.CameraException

object SpaceBudget {
    const val RESERVE = 8_388_608L

    fun add(a: Long, b: Long): Long =
        if (a < 0 || b < 0 || b > Long.MAX_VALUE - a) Long.MAX_VALUE else a + b

    // Internal usableSpace already excludes any staged input. A SAF target may use another volume.
    fun checkOutput(directory: java.io.File, estimate: Long, folder: String) {
        val target = if (folder == DEFAULT_FOLDER) estimate else 0L
        if (directory.usableSpace < required(estimate,target))
            throw CameraException(CameraError.NoSpace,"output.preflight")
    }

    fun required(stage: Long, output: Long, transform: Long = 0L) =
        add(RESERVE,add(stage,add(output,transform)))
}

fun Throwable.isStorageFull(): Boolean {
    if (this is SecurityException || this is java.util.concurrent.CancellationException) return false
    return generateSequence(this) { it.cause }.take(16).any {
        when (it) {
            is CameraException -> it.error == CameraError.NoSpace
            is android.system.ErrnoException -> it.errno == android.system.OsConstants.ENOSPC
            is java.io.IOException -> it.message?.let { message ->
                "ENOSPC" in message || message.contains("no space left on device", ignoreCase = true)
            } == true
            else -> false
        }
    }
}

class SpeedWindow(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val points = ArrayDeque<Pair<Long, Long>>().apply { add(clock() to 0L) }
    fun sample(bytes: Long, force: Boolean = false): Long? {
        val now = clock()
        if (bytes < points.last().second || (!force && now - points.last().first < 250)) return null
        while (points.isNotEmpty() && now - points.first().first > 5000) points.removeFirst()
        val first = points.firstOrNull()
        points.add(now to bytes)
        if (first == null || now <= first.first) return 0L
        return ((bytes - first.second) * 1000.0 / (now - first.first)).toLong()
    }
}

data class TaskAddress(val batch: String, val task: String, val attempt: Int) {
    fun matches(t: TransferTask) = batch == t.batchId && task == t.taskId && attempt == t.attempt
    fun actionable(t: TransferTask) = matches(t) && !t.cancelled && t.phase in
        setOf(Phase.Queued, Phase.Resolving, Phase.Copying, Phase.Verifying)
}

object QueuePolicy {
    fun canNotify(api: Int,granted: Boolean) = api < 33 || granted

    fun notificationTask(rows: List<TransferTask>): TransferTask? {
        val eligible = rows.filterNot { it.source.key.startsWith("local:") || it.cancelled }
        return eligible.firstOrNull { it.phase in setOf(Phase.Resolving,Phase.Copying,Phase.Verifying,Phase.Publishing) }
            ?: eligible.firstOrNull { it.phase == Phase.Queued && !it.pauseRequested }
    }

    // Candidates are suggestions only. Even a single result requires explicit selection.
    fun candidate(old: MediaEntry, fresh: MediaEntry) =
        old.epoch != fresh.epoch && old.kind == fresh.kind && old.name == fresh.name &&
            old.format == fresh.format && (old.device == null || fresh.device == null || old.device == fresh.device)

    fun rematch(old: MediaEntry, candidates: List<MediaEntry>): MediaEntry? {
        if (old.device.isNullOrBlank() || old.fingerprint.isNullOrBlank()) return null
        return candidates.singleOrNull { f ->
            f.device == old.device && f.fingerprint == old.fingerprint && f.name == old.name &&
                f.directory == old.directory && f.size == old.size && f.stamp == old.stamp &&
                f.kind == old.kind && f.format == old.format
        }
    }

    fun relocate(t: TransferTask, destination: String): TransferTask {
        if (t.phase !in setOf(Phase.Queued, Phase.Paused, Phase.WaitingDevice, Phase.WaitingPermission) ||
            t.uri != null || t.cancelled) return t
        val moved = t.copy(destination = destination).retry()
        return if (t.phase == Phase.WaitingDevice || t.phase == Phase.Paused)
            moved.next(t.phase, t.reason) else moved
    }
}
