package local.z30.assistant.camera

import kotlinx.coroutines.test.runTest
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import org.junit.Assert.*
import org.junit.Test

class SampleDeleteTest {
    @Test fun u05TimeoutOrCancellationCannotReachDelete() = runTest {
        val fake = FakeCameraPort({ byteArrayOf(1) },Scenario(latency = 0))
        var sent = 0
        val port = object : CameraPort by fake {
            override suspend fun deleteOne(confirmed: ConfirmedObject): CommandResult {
                sent++
                return fake.deleteOne(confirmed)
            }
        }
        val sessions = CameraSessionManager(port,backgroundScope)
        val device = sessions.open(Target.Simulated)
        val file = sessions.info(ObjectRef(device.epoch,1u,1u))
        for (expired in listOf(true,false)) {
            var now = 0L
            val guard = DeleteGuard { now }
            guard.confirm(setOf(file.ref))
            if (expired) now = 60000L else guard.cancel()
            assertFalse(sessions.removeSample(file,guard))
        }
        assertEquals(0,sent)
        assertEquals(file,sessions.info(file.ref))
        sessions.close()
    }

    @Test fun u05OnlyConfirmedMemberIsRemoved() = runTest {
        val port = FakeCameraPort({ byteArrayOf(1) }, Scenario(latency = 0))
        val sessions = CameraSessionManager(port, backgroundScope)
        val device = sessions.open(Target.Simulated)
        val jpeg = sessions.info(ObjectRef(device.epoch,1u,1u))
        val nef = sessions.info(ObjectRef(device.epoch,1u,2u))
        val confirmation = DeleteGuard { 1L }
        confirmation.confirm(setOf(jpeg.ref))
        assertFalse(sessions.removeSample(nef, confirmation))
        assertTrue(sessions.removeSample(jpeg, confirmation))
        assertEquals(nef, sessions.info(nef.ref))
        val remaining = sessions.handles(device.storage.single(), HandleScope.All)
        assertFalse(1u in remaining)
        assertTrue(2u in remaining)
        sessions.close()
    }
}
