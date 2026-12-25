package local.z30.assistant

import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import local.z30.assistant.app.PlatformBindings
import local.z30.assistant.camera.CameraFactory
import local.z30.assistant.camera.model.*
import org.junit.Assert.assertEquals
import org.junit.Test

class RealBindingsTest {
    @Test fun factoryRejectsOtherBackendAndReportsUnavailableFeatures() = runTest {
        val port = CameraFactory.createPort()
        assertEquals(false, port.simulated)
        val wrong = runCatching { port.open(Target.Simulated, UUID.randomUUID()) }
        assertEquals(CameraError.WrongTarget, (wrong.exceptionOrNull() as CameraException).error)

        val pending = listOf(
            runCatching { port.open(Target.UsbRead(1), UUID.randomUUID()) }.exceptionOrNull(),
            runCatching { PlatformBindings.audio().frames().first() }.exceptionOrNull(),
            runCatching { PlatformBindings.transfers().start(UUID.randomUUID()) }.exceptionOrNull()
        )
        pending.forEach { assertEquals(CameraError.Unsupported, (it as CameraException).error) }
    }
}
