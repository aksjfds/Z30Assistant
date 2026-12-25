package local.z30.assistant.camera

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import org.junit.Assert.*
import org.junit.Test

private class TestPort : CameraPort by UnavailableCameraPort(simulated = true) {
    val started = CompletableDeferred<Unit>()
    var gate: CompletableDeferred<Unit>? = null
    var opens = 0
    var replyEpoch: UUID? = null
    override suspend fun open(target: Target, epoch: UUID): DeviceCaps {
        opens++
        started.complete(Unit)
        gate?.await()
        return DeviceCaps(replyEpoch ?: epoch, Backend.Simulated, "sample", null, null, emptyMap())
    }
}

class CameraSessionTest {
    @Test fun closingDuringOpenRejectsLateSuccess() = runTest {
        val gate = CompletableDeferred<Unit>()
        val port = TestPort().also { it.gate = gate }
        val manager = CameraSessionManager(port)
        val pending = async { runCatching { manager.open(Target.Simulated) } }
        port.started.await()
        manager.close()
        assertEquals(SessionState.Idle, manager.state.value)
        gate.complete(Unit)
        val error = pending.await().exceptionOrNull() as CameraException
        assertEquals(CameraError.StaleEpoch, error.error)
        assertEquals(SessionState.Idle, manager.state.value)
    }

    @Test fun sameHandleCannotCrossSessionBoundary() = runTest {
        val port = TestPort()
        val manager = CameraSessionManager(port)
        val first = manager.open(Target.Simulated)
        val ref = ObjectRef(first.epoch, 1u, 7u)
        assertEquals(first, manager.requireCurrent(ref))
        assertEquals(Support.Unknown, first.availability(Capability.Delete).status)
        manager.close()
        val second = manager.open(Target.Simulated)
        assertNotEquals(first.epoch, second.epoch)
        val failure = assertThrows(CameraException::class.java) { manager.requireCurrent(ref) }
        assertEquals(CameraError.StaleEpoch, failure.error)
        assertEquals(second, manager.requireCurrent(ref.copy(epoch = second.epoch)))
    }

    @Test fun staleOpenCannotPublishReady() = runTest {
        val port = TestPort().apply { replyEpoch = UUID.randomUUID() }
        val manager = CameraSessionManager(port)
        val error = runCatching { manager.open(Target.Simulated) }.exceptionOrNull()
        assertEquals(CameraError.StaleEpoch, (error as CameraException).error)
        assertEquals(CameraError.StaleEpoch, (manager.state.value as SessionState.Unavailable).error)
    }

    @Test fun overlappingConnectionIntentCannotReplaceReadySession() = runTest {
        val port = TestPort()
        val manager = CameraSessionManager(port)
        val caps = manager.open(Target.Simulated)
        val error = runCatching { manager.open(Target.Simulated) }.exceptionOrNull()
        assertEquals(CameraError.Busy, (error as CameraException).error)
        assertEquals(1, port.opens)
        assertEquals(SessionState.Ready(caps), manager.state.value)
    }
}
