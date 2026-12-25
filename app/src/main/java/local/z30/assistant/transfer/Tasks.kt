package local.z30.assistant.transfer

import androidx.room.*
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import local.z30.assistant.catalog.MediaEntry

enum class Phase(val label: String) {
    Queued("等待中"), Resolving("正在核对相机文件"), Copying("正在读取"), Verifying("正在校验"),
    Publishing("正在确认保存结果"), Paused("已暂停"), WaitingDevice("等待原相机"),
    WaitingPermission("等待目录授权"), NeedsReview("待核对，未计为成功"),
    Archived("已采用副本，原目标未确认"),
    Done("已保存"), Skipped("已跳过重复文件"), Failed("失败"), Cancelled("已取消");
    fun terminal() = this in setOf(Done, Skipped, Failed, Cancelled, Archived)
}

@Entity(tableName = "tasks", indices = [Index(value = ["activeKey"], unique = true),
    Index(value = ["phase", "batchId", "orderIndex"])])
data class TransferTask(
    @PrimaryKey val taskId: String,
    val batchId: String, val orderIndex: Int, @Embedded(prefix = "src_") val source: MediaEntry,
    val destination: String, val small: Boolean, val activeKey: String?,
    val connection: String? = null,
    val phase: Phase = Phase.Queued, val attempt: Int = 1, val pauseRequested: Boolean = false,
    val cancelled: Boolean = false, val tempName: String = "", val uri: String? = null,
    val bytes: Long = 0, val outputSize: Long? = null, val streamHash: String? = null,
    val inputHash: String? = null, val outputHash: String? = null, val verification: String = "",
    val copyOf: String? = null, val resolvedBy: String? = null,
    val reason: String = "", val created: Long = System.currentTimeMillis(), val updated: Long = created
) {
    // Publishing always persists the output digest and size before creating any public target.
    fun unverifiedSource() = phase == Phase.NeedsReview && !source.key.startsWith("local:") &&
        source.size == null && inputHash != null && bytes > 0 && uri == null &&
        outputHash == null && outputSize == null && activeKey == uniqueKey()

    fun replacementFor(parent: TransferTask) =
        copyOf == parent.taskId && source == parent.source && small == parent.small &&
            taskId != parent.taskId && inputHash != null && inputHash == parent.inputHash &&
            outputHash != null && outputHash == parent.outputHash &&
            outputSize != null && outputSize == parent.outputSize &&
            phase in setOf(Phase.Done,Phase.Archived)

    fun filename() = if (small) source.name.substringBeforeLast('.') + "_small.jpg" else source.name
    fun recipe() = if (small) "jpeg-2048-q85-v1" else "original"
    fun uniqueKey() = listOf(source.ratingKey(), destination, recipe()).joinToString("") { "${it.length}:$it" }
    fun next(state: Phase, note: String = "") = copy(phase = state, reason = note,
        updated = System.currentTimeMillis(), activeKey = if (state.terminal()) null else activeKey)
    fun blocksDeletion(ref: local.z30.assistant.camera.model.ObjectRef) = !phase.terminal() && source.ref() == ref
    fun matches(other: TransferTask) = taskId == other.taskId && batchId == other.batchId && attempt == other.attempt
    fun retry() = create(batchId, orderIndex, source, destination, small).copy(
        connection = connection, taskId = taskId, attempt = attempt + 1, tempName = "z30-$taskId-${attempt + 1}", created = created, pauseRequested = pauseRequested,
        phase = if (pauseRequested) Phase.Paused else Phase.Queued)
    companion object {
        fun create(batch: String, i: Int, file: MediaEntry, folder: String, small: Boolean): TransferTask {
            val t = TransferTask(UUID.randomUUID().toString(), batch, i, file, folder, small, null)
            return t.copy(activeKey = t.uniqueKey(), tempName = "z30-${t.taskId}-1")
        }
    }
}

@Dao
interface TransferDao {
    @Query("SELECT * FROM tasks ORDER BY created, orderIndex") fun observe(): Flow<List<TransferTask>>
    @Query("SELECT * FROM tasks ORDER BY created, orderIndex") suspend fun all(): List<TransferTask>
    @Query("SELECT * FROM tasks WHERE taskId=:id") suspend fun get(id: String): TransferTask?
    @Query("SELECT * FROM tasks WHERE phase='Queued' AND pauseRequested=0 ORDER BY created, orderIndex LIMIT 1")
    suspend fun next(): TransferTask?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(tasks: List<TransferTask>): List<Long>
    @Query("UPDATE tasks SET pauseRequested=:value, phase=CASE WHEN :value AND phase='Queued' THEN 'Paused' WHEN NOT :value AND phase='Paused' THEN 'Queued' ELSE phase END WHERE batchId=:batch AND phase NOT IN ('Done','Skipped','Failed','Cancelled','Archived')")
    suspend fun pauseBatch(batch: String, value: Boolean)
    @Transaction suspend fun relocateBatch(address: TaskAddress, destination: String) {
        val task = checkNotNull(get(address.task))
        check(address.matches(task) && task.phase == Phase.WaitingPermission)
        all().filter { it.batchId == address.batch }.forEach {
            val moved = QueuePolicy.relocate(it, destination)
            if (moved != it) update(moved)
        }
    }
    @Transaction suspend fun notificationPause(address: TaskAddress) {
        val t = get(address.task) ?: return
        if (address.actionable(t)) pauseBatch(address.batch, true)
    }
    @Query("UPDATE tasks SET phase='WaitingDevice', reason='等待原相机' WHERE phase='Queued' AND src_epoch=:epoch")
    suspend fun waitForDevice(epoch: String)
    @Update suspend fun update(task: TransferTask)
    @Transaction suspend fun change(t: TransferTask, transform: (TransferTask) -> TransferTask): TransferTask? {
        val old = get(t.taskId) ?: return null
        if (!old.matches(t)) return null
        return transform(old).also { update(it) }
    }
}

object PublishRecovery {
    fun afterCrash(t: TransferTask): Phase = if (t.cancelled && t.phase in
        setOf(Phase.Queued,Phase.Resolving,Phase.Copying,Phase.Verifying)) Phase.Cancelled else when (t.phase) {
        Phase.Queued, Phase.Resolving, Phase.Copying -> Phase.WaitingDevice
        Phase.Verifying -> if (t.inputHash != null && t.bytes > 0) Phase.Verifying else Phase.WaitingDevice
        Phase.Publishing -> if (t.uri == null || t.outputHash == null) Phase.NeedsReview else Phase.Publishing
        else -> t.phase
    }
    fun duplicate(t: TransferTask, old: TransferTask, actual: String?): Boolean =
        t.source.device != null && t.source.device == old.source.device &&
        t.source.directory == old.source.directory && t.source.name == old.source.name &&
        old.phase == Phase.Done && t.recipe() == old.recipe() && t.destination == old.destination &&
        t.inputHash != null && t.inputHash == old.inputHash && actual != null && actual == old.outputHash

    fun verify(received: Long, staged: Long, expected: Long?, stream: String?, hash: String, reliable: Boolean): Phase {
        if (received <= 0 || received != staged || (expected != null && received != expected) ||
            (stream != null && stream != hash)) return Phase.Failed
        return if (reliable || expected != null) Phase.Verifying else Phase.NeedsReview
    }
}
