package local.z30.assistant.transfer

import android.net.Uri
import java.io.File
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.launch
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.Target
import local.z30.assistant.camera.model.ObjectRef
import local.z30.assistant.catalog.MediaEntry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class MemoryTasks : TransferDao {
    val rows = MutableStateFlow(emptyList<TransferTask>())
    override fun observe() = rows
    override suspend fun all() = rows.value
    override suspend fun get(id: String) = all().find { it.taskId == id }
    override suspend fun next() = all().find { it.phase == Phase.Queued && !it.pauseRequested }
    override suspend fun add(tasks: List<TransferTask>): List<Long> = tasks.map { t ->
        if (rows.value.any { it.activeKey == t.activeKey }) -1L
        else { rows.value += t; rows.value.size.toLong() }
    }
    override suspend fun update(task: TransferTask) {
        rows.value = all().map { if (it.taskId == task.taskId) task else it }
    }
    override suspend fun pauseBatch(batch: String, value: Boolean) {
        rows.value = all().map {
            if (it.batchId != batch || it.phase.terminal()) it
            else it.copy(pauseRequested = value, phase = when {
                value && it.phase == Phase.Queued -> Phase.Paused
                !value && it.phase == Phase.Paused -> Phase.Queued
                else -> it.phase
            })
        }
    }
    override suspend fun waitForDevice(epoch: String) {
        rows.value = all().map { if (it.source.epoch == epoch && it.phase == Phase.Queued)
            it.next(Phase.WaitingDevice) else it }
    }
}

private class LocalTargets(private val root: File) : TransferStorage {
    override val folder = MutableStateFlow("local")
    override val temporary = MutableStateFlow(false)
    override fun reset() = Unit
    override fun choose(uri: Uri, flags: Int, asDefault: Boolean) = false
    var granted = true
    override fun writable(location: String) = granted
    override fun staging(t: TransferTask) = File(root, t.tempName)
    override fun hash(uri: String) = File(uri).inputStream().sha()
    var writeFailure: Exception? = null
    override fun publication(t: TransferTask, file: File?) = object : PublicationTarget {
        override fun create() = File(root, t.tempName + ".saved").absolutePath
        override fun write(uri: String) { writeFailure?.let { throw it }; checkNotNull(file).copyTo(File(uri)) }
        override fun hash(uri: String) = this@LocalTargets.hash(uri)
        override fun finish(uri: String) { check(File(uri).exists()) }
    }
}

class QueueRunnerTest {
    @get:Rule val temp = TemporaryFolder()
    private val dao = MemoryTasks()
    private val camera = FakeCameraPort({ byteArrayOf(1, 2, it.toByte(), 4) }, Scenario(latency = 0))
    private lateinit var sessions: CameraSessionManager
    private lateinit var targets: LocalTargets
    private lateinit var queue: QueueRunner

    @Test fun cancelledVerifiedFileIsNeverPublishedOnStartup() = runTest {
        val manager = CameraSessionManager(camera,backgroundScope,StandardTestDispatcher(testScheduler))
        val target = LocalTargets(temp.root)
        val source = MediaEntry("fixture","epoch",null,1,1,"DCIM","A.JPG","",
            local.z30.assistant.catalog.Kind.JPEG,4,1,1,false,null,0x3801)
        val task = TransferTask.create("fixture",0,source,"local",false)
        val file = target.staging(task)
        file.writeText("data")
        dao.add(listOf(task.copy(bytes = file.length(),inputHash = file.inputStream().sha(),
            phase = Phase.Verifying,cancelled = true)))
        val runner = QueueRunner(dao,manager,target,backgroundScope)
        assertEquals(Phase.Cancelled,runner.localRecord(task.taskId)?.phase)
        assertFalse(file.exists())
        assertFalse(File(temp.root,task.tempName+".saved").exists())
    }

    @Test fun localPublicationRefusesSourceBeforeWriting() = runTest {
        val original = temp.newFile("original.jpg").apply { writeText("original") }
        val stage = temp.newFile("edit.jpg").apply { writeText("copy") }
        var writes = 0
        val actual = LocalTargets(temp.root)
        val invalid = object : TransferStorage by actual {
            override fun publication(t: TransferTask,file: File?) = object : PublicationTarget by actual.publication(t,file) {
                override fun create() = original.absolutePath
                override fun write(uri: String) { writes++ }
            }
        }
        val manager = CameraSessionManager(camera,backgroundScope,StandardTestDispatcher(testScheduler))
        val runner = QueueRunner(dao,manager,invalid,backgroundScope)
        assertTrue(runCatching {
            runner.publishLocal(stage,"output.jpg","local",1,1,sourceUris = setOf(original.absolutePath))
        }.isFailure)
        assertEquals(0,writes)
        assertEquals("original",original.readText())
        assertEquals(Phase.NeedsReview,dao.all().single().phase)
    }

    private suspend fun TestScope.prepare(handles: List<Int>): List<MediaEntry> {
        sessions = CameraSessionManager(camera, backgroundScope, StandardTestDispatcher(testScheduler))
        val d = sessions.open(Target.Simulated)
        targets = LocalTargets(temp.root)
        queue = QueueRunner(dao, sessions, targets, backgroundScope)
        return handles.map {
            checkNotNull(MediaEntry.from(d.identityDigest, sessions.info(ObjectRef(d.epoch,1u,it.toUInt()))))
        }
    }

    @Test fun onlyUnpublishedSourceCanBeDiscardedAndQueuedAgain() = runTest {
        val source = prepare(listOf(1)).single().copy(size = null)
        val task = TransferTask.create("source",0,source,"local",false)
        val stage = targets.staging(task).apply { writeText("data") }
        val row = task.copy(phase = PublishRecovery.verify(4,4,null,null,"hash",false),
            bytes = 4,inputHash = stage.inputStream().sha())
        queue.localRecord(task.taskId)
        dao.add(listOf(row))
        assertFalse(queue.discardSource(row.copy(attempt = 2)))
        queue.reconcile(row)
        assertEquals(row,dao.get(task.taskId))
        assertTrue(stage.exists())
        assertTrue(queue.discardSource(row))
        assertFalse(queue.discardSource(row))
        assertFalse(stage.exists())
        assertEquals(Phase.Cancelled,dao.get(task.taskId)?.phase)
        assertNull(dao.get(task.taskId)?.activeKey)
        // Simulate process death after the DB commit and before private cleanup.
        stage.writeText("leftover")
        val restarted = QueueRunner(dao,sessions,targets,backgroundScope)
        assertEquals(Phase.Cancelled,restarted.localRecord(task.taskId)?.phase)
        assertFalse(stage.exists())
        assertTrue(restarted.enqueue(listOf(source),"local",false))
    }

    @Test fun publicationWithoutUriNeverAllowsDiscardEvenAfterRestart() = runTest {
        val source = prepare(listOf(1)).single().copy(size = null)
        queue.localRecord("unused")
        val hash = "data".byteInputStream().sha()
        val row = TransferTask.create("publish",0,source,"local",false)
            .copy(phase = Phase.Publishing,bytes = 4,inputHash = hash,outputHash = hash,outputSize = 4)
        dao.add(listOf(row))
        val stage = targets.staging(row).apply { writeText("data") }
        val restarted = QueueRunner(dao,sessions,targets,backgroundScope)
        val review = checkNotNull(restarted.localRecord(row.taskId))
        assertEquals(Phase.NeedsReview,review.phase)
        assertFalse(restarted.discardSource(review))
        assertTrue(stage.exists())
        assertTrue(restarted.saveSeparate(review))
        assertTrue(restarted.saveSeparate(review))
        val saved = dao.all().single { it.copyOf == row.taskId }
        assertFalse(restarted.acceptCopy(review,row.taskId))
        assertTrue(restarted.acceptCopy(review,saved.taskId))
        assertNull(dao.get(row.taskId)?.uri)
        assertEquals(saved.uri,restarted.exportRecord(row.taskId)?.uri)
        assertFalse(stage.exists())
        File(checkNotNull(saved.uri)).delete()
        assertEquals(Phase.Archived,restarted.exportRecord(row.taskId)?.phase)
    }

    @Test fun fullStageAndCompressionPauseBeforeAnyPublication() = runTest {
        val files = prepare(listOf(1,3))
        queue.localRecord("unused")
        val full = object : TransferStorage by targets {
            override fun stageTarget(file: File,check: () -> Unit) = object : OutputTarget() {
                override fun openStream() = object : DataSink {
                    override fun write(bytes: ByteArray,offset: Int,count: Int) {
                        file.writeBytes(bytes.copyOfRange(offset,offset + count))
                        throw local.z30.assistant.camera.model.CameraException(
                            local.z30.assistant.camera.model.CameraError.NoSpace,"write")
                    }
                    override fun close() = Unit
                }
            }
        }
        val staging = QueueRunner(dao,sessions,full,backgroundScope)
        staging.enqueue(files,"local",false)
        staging.drain()
        assertTrue(dao.all().all { it.phase == Phase.Paused && it.pauseRequested && it.uri == null })
        assertFalse(targets.staging(dao.all().first()).exists())
        val broken = object : TransferStorage by targets {
            override fun compress(input: File): File = throw java.io.IOException("ENOSPC")
        }
        val compression = QueueRunner(dao,sessions,broken,backgroundScope)
        assertTrue(compression.enqueue(files,"local",true))
        compression.drain()
        assertEquals(4,dao.all().size)
        assertTrue(dao.all().all { it.phase == Phase.Paused && it.pauseRequested && it.uri == null })
        assertTrue(dao.all().none { targets.staging(it).exists() })
    }

    @Test fun fullTargetRetainsPublicationAndPausesRemainingDownloads() = runTest {
        val files = prepare(listOf(1,2))
        targets.writeFailure = java.io.IOException("write",java.io.IOException("ENOSPC"))
        queue.enqueue(files,"local",false)
        queue.drain()
        val (first,second) = dao.all()
        assertEquals(Phase.NeedsReview,first.phase)
        assertNotNull(first.uri)
        assertTrue(targets.staging(first).exists())
        assertFalse(queue.discardSource(first))
        assertEquals(Phase.Paused,second.phase)
        assertTrue(second.pauseRequested)
        assertNull(dao.next())
    }

    @Test fun separateCopyKeepsUnknownTargetAndBothJournalEntries() = runTest {
        val source = prepare(listOf(1)).single()
        queue.localRecord("unused")
        val task = TransferTask.create("batch",0,source,"local",false)
        val original = temp.newFile("changed.jpg").apply { writeText("changed") }
        val part = targets.staging(task).apply { writeText("data") }
        val hash = part.inputStream().sha()
        val record = task.copy(phase = Phase.NeedsReview,inputHash = hash,bytes = 4,
            outputHash = hash,outputSize = 4,uri = original.absolutePath)
        dao.add(listOf(record))
        queue.reconcile(record)
        assertEquals(Phase.NeedsReview,dao.get(record.taskId)?.phase)
        assertTrue(queue.saveSeparate(record))
        val saved = dao.all().last()
        assertEquals(Phase.Done,saved.phase)
        assertTrue(saved.verification.contains(record.taskId))
        assertEquals(hash,targets.hash(checkNotNull(saved.uri)))
        assertEquals("changed",original.readText())
        assertTrue(part.exists())
        assertEquals(Phase.NeedsReview,dao.get(record.taskId)?.phase)
        val restarted = QueueRunner(dao,sessions,targets,backgroundScope)
        assertEquals(Phase.NeedsReview,restarted.exportRecord(record.taskId)?.phase)
        val copy = File(checkNotNull(saved.uri))
        copy.writeText("tampered")
        assertFalse(restarted.acceptCopy(record,saved.taskId))
        assertTrue(part.exists())
        copy.writeText("data")
        assertFalse(restarted.acceptCopy(record.copy(attempt = 2),saved.taskId))
        assertTrue(restarted.acceptCopy(record,saved.taskId))
        assertFalse(restarted.acceptCopy(record,saved.taskId))
        assertFalse(part.exists())
        val archived = checkNotNull(dao.get(record.taskId))
        assertEquals(Phase.Archived,archived.phase)
        assertNull(archived.activeKey)
        assertEquals(original.absolutePath,archived.uri)
        assertEquals("changed",original.readText())
        val again = QueueRunner(dao,sessions,targets,backgroundScope)
        assertEquals(saved,again.exportRecord(record.taskId))
        assertEquals(2,dao.all().size)
    }

    @Test fun staleOwnerCannotReleaseAnotherCameraReservation() = runTest {
        val files = prepare(listOf(1))
        queue.enqueue(files,"local",false)
        val first = Any()
        val second = Any()
        queue.reserveRemote(first)
        queue.releaseRemote(first)
        queue.reserveRemote(second)
        queue.releaseRemote(first)
        queue.drain()
        assertEquals(Phase.Queued,dao.all().single().phase)
        queue.releaseRemote(second)
        queue.drain()
        assertEquals(Phase.Done,dao.all().single().phase)
    }

    @Test fun thirtyRealQueueDecisionsIncludeDuplicateAndUnsupportedVideo() = runTest {
        val files = prepare((1..20).toList() + (1801..1810).toList())
        assertTrue(queue.enqueue(files.take(10), "local", false))
        queue.drain()
        assertTrue(queue.enqueue(files, "local", false))
        queue.drain()
        val batch = dao.all().takeLast(30)
        assertEquals(mapOf(Phase.Done to 10, Phase.Skipped to 10, Phase.Failed to 10),
            batch.groupingBy { it.phase }.eachCount())
        assertTrue(batch.all { it.activeKey == null })
        batch.filter { it.phase == Phase.Done }.forEach {
            assertEquals(it.outputHash, targets.hash(checkNotNull(it.uri)))
        }
    }

    @Test fun queuedDownloadPreventsDeletingItsSource() = runTest {
        val files = prepare(listOf(1))
        queue.enqueue(files, "local", false)
        val file = sessions.info(files.single().ref())
        val guard = DeleteGuard { 0L }
        guard.confirm(setOf(file.ref))
        assertTrue(queue.deleteSamples(listOf(file), guard).single().endsWith("未执行"))
        assertEquals(file, sessions.info(file.ref))
    }

    @Test fun r07RevocationRelocatesBatchWithoutClearingPauseOrAcceptingOldNotification() = runTest {
        val files = prepare(listOf(1,2))
        queue.enqueue(files, "local", false)
        targets.granted = false
        queue.drain()
        val old = dao.all().first()
        assertTrue(dao.all().all { it.phase == Phase.WaitingPermission })
        queue.pause(old.batchId, true)
        targets.folder.value = "new"
        targets.granted = true
        assertTrue(queue.reauthorize(old))
        queue.notification(TaskAddress(old.batchId, old.taskId, old.attempt), false)
        assertTrue(dao.all().all { it.phase == Phase.Paused && it.destination == "new" && it.attempt == 2 })
        queue.pause(old.batchId,false)
        queue.drain()
        assertTrue(dao.all().all { it.phase == Phase.Done })
    }

    @Test fun r09LockScreenFallbackAndRestartRequireExplicitResume() = runTest {
        val sources = prepare(listOf(1))
        queue.enqueue(sources, "local", false)
        queue.foregroundOnly = true
        queue.visible = false
        queue.drain()
        val old = dao.all().single()
        assertEquals(Phase.Paused, old.phase)
        queue.pause(old.batchId, false)
        val restarted = QueueRunner(dao, sessions, targets, backgroundScope)
        restarted.drain()
        assertEquals(Phase.WaitingDevice, dao.all().single().phase)
    }



    @Test fun disconnectRematchesUnderNewEpochOnceAndRestartsAtZero() = runTest {
        val files = prepare(listOf(1,2))
        queue.enqueue(files, "local", false)
        camera.scenario = Scenario(breakCopy = true, latency = 0)
        launch { sessions.state.first { it is SessionState.Retrying }; camera.scenario = Scenario(latency = 0) }
        queue.drain()
        assertTrue(dao.all().all { it.phase == Phase.Done && it.attempt == 2 &&
            it.source.epoch != files.first().epoch })
    }

    @Test fun manualSelectionRechecksCurrentObjectAndPreservesPause() = runTest {
        val current = prepare(listOf(1)).single()
        queue.localRecord("ready")
        val old = current.copy(epoch = java.util.UUID.randomUUID().toString(),key = "previous",fingerprint = null)
        val task = TransferTask.create("manual",0,old,"local",false)
            .copy(phase = Phase.WaitingDevice,pauseRequested = true)
        dao.add(listOf(task))
        assertFalse(queue.reselect(task,current.copy(size = 555L)))
        assertTrue(queue.reselect(task,current))
        assertFalse(queue.reselect(task,current))
        val restored = dao.all().single()
        assertEquals(current,restored.source)
        assertEquals(Phase.Paused,restored.phase)
        assertEquals(2,restored.attempt)
        assertEquals(0L,restored.bytes)
    }
}
