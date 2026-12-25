package local.z30.assistant.camera

import java.util.UUID
import kotlinx.coroutines.test.runTest
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import org.junit.Assert.*
import org.junit.Test

class DeleteSessionTest {
    @Test fun r02MtpSwitchReusedHandleNeverAuthorizesReplacement() = runTest {
        var sends = 0
        var opens = 0
        val port = object : UnavailableCameraPort(false) {
            override suspend fun open(target: Target, epoch: UUID): DeviceCaps {
                opens++
                return readCaps(epoch, if (target is Target.UsbRead) Backend.Mtp else Backend.UsbPtp,
                    null, "same-camera", listOf(Store(epoch,1u,100,50)), emptySet())
            }
            override suspend fun info(ref: ObjectRef) = RemoteFile(ref, "DCIM", "IMG.JPG", 0x3801u, false,
                10,20,10,null,if (opens == 1) "card-a" else "card-b",null)
            override suspend fun deleteOne(confirmed: ConfirmedObject): CommandResult {
                sends++
                return CommandResult.Accepted
            }
        }
        val manager = CameraSessionManager(port, backgroundScope)
        val d = manager.open(Target.UsbRead(7))
        val snapshot = manager.info(ObjectRef(d.epoch,1u,7u))
        val failure = runCatching { manager.prepareDeletion(listOf(snapshot)) }.exceptionOrNull()
        assertEquals(CameraError.IdentityChanged, (failure as CameraException).error)
        assertEquals(2, opens)
        assertEquals(0, sends)
        manager.close()
    }
}
