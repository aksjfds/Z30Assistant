package local.z30.assistant.transfer

import local.z30.assistant.catalog.MediaEntry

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

    fun rematch(old: MediaEntry, candidates: List<MediaEntry>): MediaEntry? {
        if (old.device == null || old.fingerprint == null) return null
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
