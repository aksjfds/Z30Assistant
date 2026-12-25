package local.z30.assistant.camera

import java.util.UUID
import local.z30.assistant.camera.model.*
import org.junit.Assert.*
import org.junit.Test

class DeleteGuardTest {
    private val file = RemoteFile(ObjectRef(UUID.randomUUID(),1u,42u), "DCIM", "x.JPG",
        0x3801u,false,123L,12,10,null,"content",null)
    private var clock = 0L
    private fun guard() = DeleteGuard { clock }.apply { confirm(setOf(file.ref)) }

    @Test fun v06SessionChangeAndHandleReuseSendNothing() {
        val g = guard()
        for (replacement in listOf(file.copy(name = "y.JPG"), file.copy(fingerprint = "changed"),
            file.copy(ref = file.ref.copy(epoch = UUID.randomUUID())), file.copy(isProtected = true)))
            assertNull(g.authorize(file, replacement))
        g.cancel()
        assertNull(g.authorize(file, file))
    }
    @Test fun r02ExpiryAndOneTimeConsumption() {
        val g = guard()
        val token = checkNotNull(g.authorize(file, file))
        assertTrue(token.consume())
        assertFalse(token.consume())
        assertNull(g.authorize(file, file))
        val late = guard()
        clock = 60000
        assertNull(late.authorize(file, file))
    }
    @Test fun protectedFoldersAndWildcardNeverAuthorized() {
        for (bad in listOf(file.copy(format = 0x3001u), file.copy(isProtected = true),
            file.copy(ref = file.ref.copy(handle = UInt.MAX_VALUE)), file.copy(fingerprint = null))) {
            val g = DeleteGuard { 0L }
            g.confirm(setOf(bad.ref))
            assertNull(g.authorize(bad,bad))
        }
    }
}
