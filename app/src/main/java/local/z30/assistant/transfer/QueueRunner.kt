package local.z30.assistant.transfer

import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.catalog.*

private const val DISCARD_REASON = "已放弃未核实长度的私有暂存"

class QueueRunner(private val dao: TransferDao, private val sessions: CameraSessionManager,
                  val storage: TransferStorage, private val scope: CoroutineScope) : TransferExecutor {
    private val lock = Mutex()
    private val reviewLock = Mutex()
    private val owner = java.util.concurrent.atomic.AtomicReference<Any?>(null)
    private val remoteRequested get() = owner.get() != null

    suspend fun reserveRemote(token: Any) {
        check(owner.compareAndSet(null,token)) { "相机正在使用中" }
        try {
            lock.withLock { recovery.await() }
            check(owner.get() === token) { "已退出遥控" }
        } catch (failure: Throwable) {
            releaseRemote(token)
            throw failure
        }
    }

    fun releaseRemote(token: Any) = owner.compareAndSet(token,null)

    private val stopped = ConcurrentHashMap.newKeySet<String>()
    val tasks = dao.observe().stateIn(scope, SharingStarted.Eagerly, emptyList())
    val progress = MutableStateFlow<Pair<String, Long>?>(null)
    val rate = MutableStateFlow(0L)
    val running = MutableStateFlow(false)
    val focus = MutableStateFlow<TaskAddress?>(null)
    val defaultSmall = MutableStateFlow(false)
    val message = MutableStateFlow("")
    @Volatile var foregroundOnly = false
    @Volatile var visible = true
    private val recovery = scope.async {
        for (t in dao.all()) {
            when (val phase = PublishRecovery.afterCrash(t)) {
                Phase.Cancelled -> if (t.phase != Phase.Cancelled || (t.cancelled && t.uri == null && t.outputHash == null)) {
                    if (t.phase != Phase.Cancelled) dao.update(t.next(phase,"取消后恢复"))
                    storage.staging(t).delete()
                }
                Phase.Archived -> storage.staging(t).delete()
                Phase.Publishing -> reconcile(t)
                Phase.Verifying -> runCatching { publish(t, t.activeKey?.startsWith("review:") == true) }.onFailure { fail(t, it) }
                Phase.WaitingDevice -> {
                    storage.staging(t).delete()
                    dao.update(t.next(phase))
                }
                else -> if (phase != t.phase) dao.update(t.next(phase, "目标归属无法确认"))
            }
        }
    }

    private val admission = Mutex()
    suspend fun deleteSamples(files: List<RemoteFile>, guard: DeleteGuard,
                              report: (List<String>) -> Unit = {}): List<String> = admission.withLock {
        recovery.await()
        check(sessions.simulated && !remoteRequested)
        val busy = dao.all()
        val result = mutableListOf<String>()
        var stop = false
        for (file in files) {
            val status = when {
                stop || busy.any { it.blocksDeletion(file.ref) } -> "未执行"
                else -> try {
                    if (sessions.removeSample(file, guard)) "已确认删除"
                    else { stop = true; "未通过复核" }
                } catch (e: Exception) { stop = true; "待核对" }
            }
            result.add(file.name + " · " + status)
            report(result.toList())
        }
        guard.cancel()
        result
    }

    suspend fun enqueue(files: List<MediaEntry>, folder: String, small: Boolean): Boolean {
        recovery.await()
        if (files.isEmpty() || folder.isBlank() || files.any { small && it.kind != Kind.JPEG }) return false
        val ready = (sessions.state.value as? SessionState.Ready)?.device ?: return false
        if (files.any { it.epoch != ready.epoch.toString() }) return false
        val id = UUID.randomUUID().toString()
        val rows = admission.withLock {
            val connection = sessions.connectionId?.toString() ?: return false
            dao.add(files.mapIndexed { i, f ->
                TransferTask.create(id, i, f, folder, small).copy(connection = connection)
            })
        }
        message.value = if (rows.contains(-1L)) "已在队列中的文件不会重复添加" else ""
        return rows.any { it != -1L }
    }

    override suspend fun start(batchId: UUID) = drain()
    fun launch() { scope.launch { drain() } }
    private suspend fun candidates(device: DeviceCaps) = withContext(Dispatchers.IO) {
        device.storage.flatMap { card ->
            sessions.handles(card, HandleScope.All).mapNotNull { h ->
                if (h == 0u || h == UInt.MAX_VALUE) null
                else MediaEntry.from(device.identityDigest, sessions.info(ObjectRef(device.epoch, card.id, h)))
            }
        }
    }

    // Only a short interruption within the same user-initiated connection is eligible.
    private suspend fun recoverConnection(t: TransferTask, resumed: MutableSet<String>) {
        dao.waitForDevice(t.source.epoch)
        val ticket = t.connection ?: return
        if (sessions.connectionId?.toString() != ticket) return
        val ready = withTimeoutOrNull(45_000) {
            sessions.state.first { it !is SessionState.Retrying && it !is SessionState.Opening }
        } as? SessionState.Ready ?: return
        if (ready.device.epoch.toString() == t.source.epoch || sessions.connectionId?.toString() != ticket) return
        val waiting = dao.all().filter {
            it.connection == ticket && it.phase == Phase.WaitingDevice && !it.pauseRequested &&
                it.source.fingerprint != null && it.taskId !in resumed && it.source.epoch == t.source.epoch
        }
        if (waiting.isEmpty()) {
            message.value = "请从相册重新选择无法确认来源的文件"
            return
        }
        val index = candidates(ready.device)
        admission.withLock {
            for (old in waiting) {
                val fresh = QueuePolicy.rematch(old.source, index) ?: continue
                if (sessions.connectionId?.toString() != ticket) break
                dao.change(old) {
                    if (it.phase == Phase.WaitingDevice && !it.pauseRequested && resumed.add(it.taskId))
                        it.copy(source = fresh).retry() else it
                }
            }
        }
    }

    suspend fun drain() = lock.withLock {
        recovery.await()
        val resumed = mutableSetOf<String>()
        running.value = true
        try {
            while (true) {
                if (remoteRequested) break
                val t = dao.next() ?: break
                if (foregroundOnly && !visible) {
                    dao.pauseBatch(t.batchId, true)
                    dao.change(t) { it.next(Phase.Paused, "请回到前台后继续") }
                    break
                }
                try { transfer(t) }
                catch (e: CancellationException) {
                    withContext(NonCancellable) { fail(t, e) }
                    throw e
                }
                catch (e: Exception) {
                    fail(t, e)
                    if (dao.get(t.taskId)?.phase == Phase.WaitingDevice) {
                        try { recoverConnection(t, resumed) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { message.value = "无法确认原文件，请重新选择" }
                    }
                }
                finally { progress.value = null; stopped.remove(t.taskId) }
            }
        } finally { running.value = false }
    }

    private suspend fun transfer(task: TransferTask) {
        val t = dao.change(task) { if (it.phase == Phase.Queued) it.next(Phase.Resolving) else it }
            ?.takeIf { it.phase == Phase.Resolving } ?: return
        if (!storage.writable(t.destination)) throw SecurityException()
        val file = storage.staging(t)
        val source = t.source
        val ref = source.ref()
        val device = sessions.requireCurrent(ref)
        if (MediaEntry.from(device.identityDigest, sessions.info(ref)) != source)
            throw CameraException(CameraError.IdentityChanged, "source")
        val bytesNeeded = source.size ?: 0L
        val localOutput = if (t.destination == DEFAULT_FOLDER) bytesNeeded else 0L
        val estimate = SpaceBudget.required(bytesNeeded,localOutput,if (t.small) bytesNeeded else 0L)
        if (checkNotNull(file.parentFile).usableSpace < estimate)
            throw CameraException(CameraError.NoSpace, "stage")
        val active = dao.change(t) { it.next(Phase.Copying) } ?: return
        fun checkActive() {
            if (t.taskId in stopped || foregroundOnly && !visible) throw InterruptedException()
        }
        checkActive()
        val speed = SpeedWindow()
        rate.value = 0L
        progress.value = t.taskId to 0L
        val result = sessions.copyOriginal(ref, storage.stageTarget(file, ::checkActive)) { bytes ->
            speed.sample(bytes)?.let { average ->
                rate.value = average
                progress.value = t.taskId to bytes
            }
        }
        progress.value = t.taskId to result.sourceBytes
        checkActive()
        check(result.completed)
        val hash = file.inputStream().sha()
        val phase = PublishRecovery.verify(result.sourceBytes, file.length(), source.size, result.sourceDigest,
            hash, result.lengthSource != LengthSource.Unknown)
        val verified = dao.change(active) {
            it.copy(bytes = result.sourceBytes, inputHash = hash, streamHash = result.sourceDigest,
                verification = if (phase == Phase.NeedsReview) "无法确认原件完整长度，尚未发布"
                    else if (phase == Phase.Failed) "文件校验失败"
                    else if (result.sourceDigest == null) "已核对长度" else "传输流与暂存文件一致")
                .next(phase, if (phase == Phase.Verifying) "" else "长度或摘要无法确认")
        } ?: return
        if (phase == Phase.Verifying) publish(verified)
        else if (phase == Phase.Failed) file.delete()
    }

    private suspend fun publish(t: TransferTask, forceNew: Boolean = false) {
        if (!storage.writable(t.destination)) throw SecurityException()
        val input = storage.staging(t)
        check(input.length() == t.bytes && input.inputStream().sha() == t.inputHash)
        val previous = if (forceNew) null else dao.all().asReversed().firstOrNull { old ->
            old.uri != null && PublishRecovery.duplicate(t, old, old.outputHash) &&
                runCatching { storage.hash(old.uri) }.getOrNull() == old.outputHash
        }
        val output = if (t.small) storage.compress(input) else input
        try {
            val hash = output.inputStream().sha()
            if (forceNew) check(hash == t.outputHash && output.length() == t.outputSize)
            if (previous == null && t.destination == DEFAULT_FOLDER &&
                checkNotNull(output.parentFile).usableSpace < SpaceBudget.required(0,output.length()))
                throw CameraException(CameraError.NoSpace,"publish")
            val ready = dao.change(t) { old ->
                when {
                    old.cancelled || t.taskId in stopped -> old.next(Phase.Cancelled)
                    previous != null -> old.copy(uri = previous.uri, outputHash = previous.outputHash,
                        outputSize = previous.outputSize, verification = "已复核来源和历史文件摘要").next(Phase.Skipped)
                    else -> old.copy(outputHash = hash, outputSize = output.length()).next(Phase.Publishing)
                }
            } ?: return
            if (ready.phase != Phase.Publishing) { input.delete(); return }
            Publication.publish(ready, storage.publication(ready, output), dao::update)
            input.delete()
        } finally { if (t.small) output.delete() }
    }

    private suspend fun fail(t: TransferTask, e: Throwable) {
        val old = dao.get(t.taskId) ?: return
        if (!old.matches(t) || old.phase.terminal()) return
        val error = if (e.isStorageFull()) CameraError.NoSpace else (e as? CameraException)?.error
        val phase = when {
            old.phase == Phase.Publishing -> Phase.NeedsReview
            old.cancelled || t.taskId in stopped -> Phase.Cancelled
            old.activeKey?.startsWith("review:") == true -> Phase.Cancelled
            e is CancellationException -> Phase.WaitingDevice
            e is SecurityException -> Phase.WaitingPermission
            error == CameraError.NoSpace || e is InterruptedException || e.cause is InterruptedException -> Phase.Paused
            error in setOf(CameraError.StaleEpoch, CameraError.Disconnected, CameraError.Timeout) -> Phase.WaitingDevice
            else -> Phase.Failed
        }
        val reason = when {
            error == CameraError.NoSpace -> "存储空间不足，请释放空间后再试"
            phase == Phase.Cancelled && old.activeKey?.startsWith("review:") == true ->
                "另存未完成，请从原待核对记录重试"
            error == CameraError.StaleEpoch -> "会话已更换，请从相册重选"
            e is InterruptedException -> "前台传输已中断"
            else -> old.phase.label + " · " + (error?.name ?: e.javaClass.simpleName)
        }
        dao.change(old) { latest ->
            if (latest.cancelled && latest.phase != Phase.Publishing) latest.next(Phase.Cancelled)
            else latest.next(phase, reason)
        }
        if (phase != Phase.NeedsReview) storage.staging(old).delete()
        if (error == CameraError.NoSpace) pauseForSpace()
    }

    suspend fun pauseForSpace() {
        message.value = "存储空间不足，请释放空间后手动继续"
        dao.all().filterNot { it.phase.terminal() }.map { it.batchId }.distinct().forEach { pause(it, true) }
    }

    suspend fun localRecord(id: String): TransferTask? {
        recovery.await()
        return dao.get(id)
    }

    // Generated media bypasses the camera queue but shares its crash recovery journal.
    suspend fun publishLocal(file: java.io.File, name: String, folder: String, width: Int, height: Int,
                             id: String = UUID.randomUUID().toString(), note: String = "本地合成", sourceUris: Set<String> = emptySet()) {
        recovery.await()
        check(storage.writable(folder)) { "请重新授权保存目录" }
        if (folder == DEFAULT_FOLDER && checkNotNull(file.parentFile).usableSpace < SpaceBudget.required(0,file.length()))
            throw CameraException(CameraError.NoSpace,"local.publish")
        val key = UUID.randomUUID().toString()
        val kind = if (name.endsWith(".mp4")) Kind.VIDEO else Kind.JPEG
        val source = MediaEntry("local:$key",key,null,0,0,"",name,"",kind,file.length(),
            width,height,false,null,0)
        val hash = file.inputStream().sha()
        val intent = TransferTask.create(key,0,source,folder,false).copy(taskId = id, phase = Phase.Publishing,
            inputHash = hash, outputHash = hash, bytes = file.length(), outputSize = file.length(),
            verification = note)
        val stage = storage.staging(intent)
        currentCoroutineContext().ensureActive()
        check(file.renameTo(stage)) { "无法暂存合成结果" }
        withContext(NonCancellable) {
            try {
                check(dao.add(listOf(intent)).single() != -1L)
                val target = storage.publication(intent,stage)
                val protectedTarget = object : PublicationTarget by target {
                    override fun create(): String = target.create().also {
                        check(it !in sourceUris) { "提供方返回了原件 URI，已拒绝写入" }
                    }
                }
                Publication.publish(intent,protectedTarget,dao::update)
                stage.delete()
            } catch (failure: Exception) {
                val old = dao.get(intent.taskId)
                if (old == null) stage.delete()
                else if (old.phase == Phase.Publishing)
                    dao.update(old.next(Phase.NeedsReview,"本地合成保存结果待核对"))
                if (failure.isStorageFull()) pauseForSpace()
                throw IllegalStateException("保存未确认，请在传输页核对",failure)
            }
        }
    }

    suspend fun saveSeparate(t: TransferTask): Boolean {
        recovery.await()
        return lock.withLock { reviewLock.withLock { saveSeparateLocked(t) } }
    }

    private suspend fun saveSeparateLocked(t: TransferTask): Boolean {
        val old = dao.get(t.taskId) ?: return false
        if (!old.matches(t) || old.phase != Phase.NeedsReview || old.outputHash == null || old.outputSize == null) return false
        // A second click may have waited for the first publication to finish.
        for (existing in dao.all()) {
            if (existing.replacementFor(old) && verifiedReplacement(old,existing.taskId) != null)
                return true
        }
        val folder = storage.folder.value
        val input = storage.staging(old)
        if (!storage.writable(folder) || !input.isFile || input.length() != old.bytes ||
            input.inputStream().sha() != old.inputHash) return false
        val fresh = TransferTask.create(UUID.randomUUID().toString(), 0, old.source, folder, old.small)
        val next = fresh.copy(copyOf = old.taskId, activeKey = "review:" + old.taskId, bytes = old.bytes,
            inputHash = old.inputHash, streamHash = old.streamHash,
            outputHash = old.outputHash, outputSize = old.outputSize,
            verification = "另存自任务 ${old.taskId} · ${old.verification}",
            phase = Phase.Verifying)
        val copied = storage.staging(next)
        return try {
            input.copyTo(copied)
            if (dao.add(listOf(next)).single() == -1L) { copied.delete(); return false }
            publish(next, forceNew = true)
            dao.get(next.taskId)?.phase == Phase.Done
        } catch (e: Exception) {
            if (dao.get(next.taskId) != null) fail(next, e) else {
                copied.delete()
                if (e.isStorageFull()) pauseForSpace()
            }
            false
        }
    }

    suspend fun discardSource(t: TransferTask): Boolean {
        recovery.await()
        if (!t.unverifiedSource()) return false
        var discarded = false
        val row = dao.change(t) { current ->
            if (current != t || !current.unverifiedSource()) current else {
                discarded = true
                current.copy(cancelled = true).next(Phase.Cancelled, DISCARD_REASON)
            }
        } ?: return false
        if (discarded) storage.staging(row).delete()
        return discarded
    }

    // Follow only explicit, durable approvals. Never substitute a same-name file.
    private suspend fun verifiedReplacement(parent: TransferTask, id: String): TransferTask? {
        var current = parent
        var nextId = id
        val seen = mutableSetOf(parent.taskId)
        while (seen.add(nextId)) {
            val copy = dao.get(nextId) ?: return null
            if (!copy.replacementFor(current)) return null
            if (copy.phase == Phase.Done) {
                val uri = copy.uri ?: return null
                if (uri == parent.uri) return null
                val actual = try { storage.hash(uri) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { return null }
                return copy.takeIf { it.outputHash == actual }
            }
            current = copy
            nextId = copy.resolvedBy ?: return null
        }
        return null
    }

    suspend fun acceptCopy(t: TransferTask, copyId: String): Boolean {
        recovery.await()
        return lock.withLock {
            reviewLock.withLock approval@{
                val old = dao.get(t.taskId) ?: return@approval false
                if (!old.matches(t) || old.phase != Phase.NeedsReview) return@approval false
                val verified = verifiedReplacement(old,copyId) ?: return@approval false
                val archived = dao.change(old) { current ->
                    if (current.phase != Phase.NeedsReview) current
                    else current.copy(resolvedBy = copyId).next(Phase.Archived,
                        "原目标状态未知，已选择核验通过的副本 · ${verified.uri}")
                }
                if (archived == null || archived.resolvedBy != copyId || archived.phase != Phase.Archived) return@approval false
                storage.staging(old).delete()
                true
            }
        }
    }

    suspend fun exportRecord(id: String): TransferTask? {
        val original = localRecord(id) ?: return null
        if (original.phase != Phase.Archived) return original
        return original.resolvedBy?.let { verifiedReplacement(original,it) } ?: original
    }

    suspend fun reconcile(t: TransferTask): Unit = reviewLock.withLock {
        val old = dao.get(t.taskId) ?: return
        if (!old.matches(t) || old.uri == null || old.phase !in setOf(Phase.Publishing, Phase.NeedsReview)) return
        val ok = runCatching { Publication.reconcile(old, storage.publication(old, null), dao::update) }.getOrDefault(false)
        if (!ok) dao.update(old.next(Phase.NeedsReview, "无法确认目标完整性，保留原对象"))
        if (ok) storage.staging(old).delete()
        Unit
    }

    suspend fun pause(batch: String, value: Boolean) = dao.pauseBatch(batch, value)

    suspend fun reauthorize(t: TransferTask, location: String = storage.folder.value): Boolean = admission.withLock {
        if (!withContext(Dispatchers.IO) { storage.writable(location) }) return@withLock false
        runCatching {
            dao.relocateBatch(TaskAddress(t.batchId, t.taskId, t.attempt), location)
            true
        }.getOrDefault(false)
    }

    suspend fun choices(t: TransferTask): List<MediaEntry> {
        val d = (sessions.state.value as? SessionState.Ready)?.device ?: return emptyList()
        if (d.epoch.toString() == t.source.epoch || t.source.key.startsWith("local:")) return emptyList()
        return candidates(d).filter { QueuePolicy.candidate(t.source,it) }
    }

    suspend fun reselect(t: TransferTask, file: MediaEntry): Boolean = admission.withLock {
        recovery.await()
        if (!QueuePolicy.candidate(t.source,file) || t.source.key.startsWith("local:")) return@withLock false
        val device = sessions.requireCurrent(file.ref())
        val ticket = sessions.connectionId ?: return@withLock false
        if (MediaEntry.from(device.identityDigest,sessions.info(file.ref())) != file) return@withLock false
        val next = dao.change(t) { current ->
            if (current != t || current.phase !in setOf(Phase.WaitingDevice,Phase.Failed) ||
                current.uri != null || ticket != sessions.connectionId) current
            else current.copy(source = file,connection = ticket.toString()).retry()
        }
        next?.attempt == t.attempt + 1
    }

    suspend fun retry(t: TransferTask) = admission.withLock {
        val current = (sessions.state.value as? SessionState.Ready)?.device
        if (current == null) {
            message.value = "请先连接原相机"
            return@withLock
        }
        val source = if (t.source.epoch == current.epoch.toString()) t.source else {
            val matches = if (current.identityDigest != null && t.source.fingerprint != null)
                candidates(current) else emptyList()
            QueuePolicy.rematch(t.source, matches) ?: run {
                message.value = "无法唯一确认原文件，请在任务详情重新选择来源"
                return@withLock
            }
        }
        runCatching {
            dao.change(t) {
                if (it.phase in setOf(Phase.Failed, Phase.WaitingDevice, Phase.WaitingPermission)) it.copy(source = source, connection = sessions.connectionId?.toString()).retry() else it
            }
        }.onFailure { message.value = "同一文件已有任务" }
        Unit
    }
    suspend fun notification(address: TaskAddress, pause: Boolean) {
        recovery.await()
        if (pause) dao.notificationPause(address)
        else dao.get(address.task)?.takeIf(address::actionable)?.let { cancelOne(it) }
    }
    suspend fun cancelOne(t: TransferTask) {
        dao.change(t) {
            when {
                it.phase.terminal() || it.phase in setOf(Phase.Publishing, Phase.NeedsReview) -> it
                it.phase in setOf(Phase.Copying, Phase.Verifying, Phase.Resolving) -> {
                    stopped.add(it.taskId)
                    it.copy(cancelled = true)
                }
                else -> it.next(Phase.Cancelled)
            }
        }
    }
    override suspend fun cancel(batchId: UUID) {
        dao.all().filter { it.batchId == batchId.toString() }.forEach { cancelOne(it) }
    }
}
