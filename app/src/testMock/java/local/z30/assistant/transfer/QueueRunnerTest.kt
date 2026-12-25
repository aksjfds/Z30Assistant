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
    override fun publication(t: TransferTask, file: File?) = object : PublicationTarget {
        override fun create() = File(root, t.tempName + ".saved").absolutePath
        override fun write(uri: String) { checkNotNull(file).copyTo(File(uri)) }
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
}
