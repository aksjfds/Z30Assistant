package local.z30.assistant

import java.util.UUID
import kotlinx.coroutines.test.runTest
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import org.junit.Assert.*
import org.junit.Test

class MockBindingsTest {
    @Test fun simulatedOnlyWithKnownCatalogCounts() = runTest {
        val port = CameraFactory.createPort { byteArrayOf(it.toByte()) }
        assertTrue(port.simulated)
        val wrong = runCatching { port.open(Target.UsbRead(1), UUID.randomUUID()) }
        assertEquals(CameraError.WrongTarget, (wrong.exceptionOrNull() as CameraException).error)
        val caps = port.open(Target.Simulated, UUID.randomUUID())
        val store = port.stores().single()
        val files = port.handles(store, HandleScope.All).map { port.info(ObjectRef(caps.epoch, store.id, it)) }
        val media = files.mapNotNull { local.z30.assistant.catalog.MediaEntry.from(caps.identityDigest, it) }
        val groups = local.z30.assistant.catalog.PairResolver.groups(media)
        assertEquals(1400, groups.size)
        assertEquals(600, groups.count { it.files.size == 2 })
        assertEquals(2000, files.size)
        assertEquals(1400, files.map { it.groupKey }.distinct().size)
        assertEquals(mapOf("JPG" to 1200, "NEF" to 700, "MOV" to 100),
            files.groupingBy { it.name.substringAfterLast('.') }.eachCount())
        assertEquals(CameraError.Unsupported, (runCatching { port.autofocus() }.exceptionOrNull() as CameraException).error)
    }
}
