package local.z30.assistant.camera

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionRaceTest {
    private val port = FakeCameraPort({ byteArrayOf(1) }, Scenario(latency = 0))
    private fun TestScope.session() = CameraSessionManager(port, backgroundScope, StandardTestDispatcher(testScheduler))

    @Test fun stoppingRetryDoesNotReopen() = runTest {
        val manager = session()
        manager.open(Target.Simulated)
        port.unplug()
        runCurrent()
        assertEquals(SessionState.Retrying(1), manager.state.value)
        manager.close()
        advanceTimeBy(8000)
        runCurrent()
        assertEquals(SessionState.Idle, manager.state.value)
    }

    @Test fun identityMismatchBlocksReconnect() = runTest {
        val manager = session()
        manager.open(Target.Simulated)
        port.scenario = Scenario(identity = "different", latency = 0)
        port.unplug()
        advanceTimeBy(1001)
        runCurrent()
        assertEquals(CameraError.IdentityChanged, (manager.state.value as SessionState.Unavailable).error)
    }

    @Test fun permissionDeniedCannotRetryForever() = runTest {
        val manager = session()
        manager.open(Target.Simulated)
        port.scenario = Scenario(failOpen = CameraError.PermissionDenied, latency = 0)
        port.unplug()
        advanceTimeBy(1001)
        runCurrent()
        assertEquals(CameraError.PermissionDenied, (manager.state.value as SessionState.Unavailable).error)
    }

    @Test fun finiteBackoffAndNoCard() = runTest {
        val manager = session()
        port.scenario = Scenario(noCard = true, latency = 0)
        assertTrue(manager.open(Target.Simulated).storage.isEmpty())
        port.scenario = Scenario(failOpen = CameraError.Disconnected, latency = 0)
        port.unplug()
        for (i in 1..3) {
            runCurrent()
            assertEquals(SessionState.Retrying(i), manager.state.value)
            advanceTimeBy(1000L shl (i - 1))
        }
        runCurrent()
        assertEquals(CameraError.Disconnected, (manager.state.value as SessionState.Unavailable).error)
    }
}
