package local.z30.assistant

import java.util.UUID
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CompletableDeferred
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import local.z30.assistant.camera.network.*
import org.junit.Assert.*
import org.junit.Test

class RealBindingsTest {
    @Test fun lateFailureCannotCloseOrUpdateNewConnection() = runTest {
        val slow = UUID.randomUUID()
        val fresh = UUID.randomUUID()
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val released = mutableListOf<UUID>()
        val port = RealCameraPort(object : Links {
            override fun devices() = emptyList<UsbCandidate>()
            override suspend fun connect(target: Target,epoch: UUID,resources: Resources,
                                         emit: (CameraEvent) -> Unit): Pair<CameraPort,DeviceCaps> {
                resources.own { released.add(epoch) }
                if (epoch == slow) {
                    started.complete(Unit)
                    resume.await()
                    resources.step(ConnectStep.UsbPermission)
                    throw CameraException(CameraError.Disconnected,"old")
                }
                resources.step(ConnectStep.Storage)
                val cards = listOf(Store(epoch,1u,100L,50L))
                val backend = object : UnavailableCameraPort(false) {
                    override suspend fun stores() = cards
                }
                return backend to readCaps(epoch,Backend.Mtp,null,"fixture",cards,setOf(0x1007,0x1008))
            }
        })
        val old = async { runCatching { port.open(Target.UsbRead(1),slow) } }
        started.await()
        port.close()
        port.open(Target.UsbRead(2),fresh)
        resume.complete(Unit)
        assertTrue(old.await().isFailure)
        assertEquals(ConnectStep.Storage,port.steps.value)
        assertEquals(fresh,port.stores().single().epoch)
        assertEquals(listOf(slow),released)
        port.close()
        assertEquals(listOf(slow,fresh),released)
    }

    @Test fun r03FallbackClosesFirstBackendBeforeOpeningSecond() = runTest {
        for (target in listOf(Target.UsbRead(1), Target.UsbControl(1))) {
            val trace = mutableListOf<String>()
            val resources = Resources()
            val first = if (target is Target.UsbRead) Backend.Mtp else Backend.UsbPtp
            val second = if (first == Backend.Mtp) Backend.UsbPtp else Backend.Mtp
            fun port(kind: Backend): CameraPort = object : UnavailableCameraPort(false) {
                override suspend fun open(target: Target, epoch: UUID): DeviceCaps {
                    trace.add("open $kind")
                    if (kind == first) throw CameraException(CameraError.Unsupported, "fixture")
                    return readCaps(epoch, kind, null, "test", emptyList(), emptySet())
                }
                override suspend fun close() { trace.add("close $kind") }
            }
            val (_, caps) = chooseUsb(target, UUID.randomUUID(), resources,
                { port(Backend.Mtp) }, { port(Backend.UsbPtp) })
            assertEquals(second, caps.backend)
            assertEquals("fixture · Unsupported", caps.fallbackReason)
            resources.close()
            resources.close()
            assertEquals(listOf("open $first", "close $first", "open $second", "close $second"), trace)
        }
    }

    @Test fun controlReconnectRetainsModeAndBindsNewUsbId() = runTest {
        for (failure in listOf(null,CameraError.PermissionDenied,CameraError.IdentityChanged)) {
            val opened = mutableListOf<Target>()
            val port = object : UnavailableCameraPort(false) {
                override suspend fun open(target: Target,epoch: UUID): DeviceCaps {
                    opened += target
                    if (opened.size == 3 && failure == CameraError.PermissionDenied)
                        throw CameraException(CameraError.PermissionDenied,"usb.reauthorize")
                    val id = if (opened.size >= 3) 42 else 7
                    val serial = if (opened.size == 3 && failure == CameraError.IdentityChanged) "other" else "same"
                    return readCaps(epoch,if (target is Target.UsbRead) Backend.Mtp else Backend.UsbPtp,
                        null,serial,emptyList(),emptySet()).copy(usbDeviceId = id)
                }
            }
            val manager = CameraSessionManager(port,backgroundScope,
                kotlinx.coroutines.test.StandardTestDispatcher(testScheduler),wait = {})
            val first = manager.open(Target.UsbRead(7))
            val control = manager.switchUsb(first.epoch)
            suspend fun lose(epoch: UUID) {
                manager.route(CameraEvent(epoch,LINK_LOST.toUShort(),null,emptyList()))
                kotlinx.coroutines.withTimeout(5000) {
                    manager.state.first { it is SessionState.Ready || it is SessionState.Unavailable }
                }
            }
            lose(control.epoch)
            assertEquals(Target.UsbControl(7,true),opened[2])
            if (failure == null) {
                lose((manager.state.value as SessionState.Ready).device.epoch)
                assertEquals(Target.UsbControl(42,true),opened[3])
            } else {
                assertEquals(failure,(manager.state.value as SessionState.Unavailable).error)
                assertEquals(3,opened.size)
            }
            manager.close()
        }
    }

    @Test fun r03SwitchDiscardsOldReferencesAndReturnsToReadOnly() = runTest {
        var active = false
        val links = object : Links {
            override fun devices() = emptyList<UsbCandidate>()
            override suspend fun connect(target: Target, epoch: UUID, resources: Resources,
                                         emit: (CameraEvent) -> Unit): Pair<CameraPort, DeviceCaps> {
                check(!active)
                active = true
                resources.own { active = false }
                return chooseUsb(target, epoch, resources, {
                    object : UnavailableCameraPort(false) {
                        override suspend fun open(target: Target, epoch: UUID) =
                            readCaps(epoch, Backend.Mtp, null, "same", listOf(Store(epoch, 1u, 10, 5)), emptySet())
                        override suspend fun handles(store: Store, scope: HandleScope) = listOf(0x80000001u)
                    }
                }, { throw CameraException(CameraError.Unsupported, "raw") })
            }
        }
        val manager = CameraSessionManager(CameraFactory.createPort(links), backgroundScope)
        val first = manager.open(Target.UsbRead(1))
        val second = manager.switchUsb(first.epoch)
        assertNotEquals(first.epoch, second.epoch)
        assertEquals(Backend.Mtp, second.backend)
        assertEquals("raw · Unsupported", second.fallbackReason)
        assertThrows(CameraException::class.java) { manager.requireCurrent(ObjectRef(first.epoch, 1u, 1u)) }
        assertEquals(listOf(0x80000001u), manager.handles(second.storage.single(), HandleScope.Root))
        manager.close()
        assertFalse(active)
    }

    @Test fun r09PrivateCameraNetworkAndRejectedAddresses() {
        val phone = parseLocalAddress("192.168.1.2")
        assertTrue(sameSubnet(phone, 24, parseLocalAddress("192.168.1.1")))
        assertFalse(sameSubnet(phone, 24, parseLocalAddress("192.168.2.1")))
        listOf("localhost", "::1", "127.0.0.1", "8.8.8.8", "192.168.0.256").forEach {
            assertThrows(CameraException::class.java) { parseLocalAddress(it) }
        }
    }

    @Test fun r09FailureReleasesResourcesAndNeverEnablesReads() = runTest {
        for (reason in listOf(CameraError.NoNetwork, CameraError.IdentityChanged, CameraError.AccessDenied)) {
            var released = 0
            val port = CameraFactory.createPort(object : Links {
                override fun devices() = emptyList<UsbCandidate>()
                override suspend fun connect(target: Target, epoch: UUID, resources: Resources,
                                             emit: (CameraEvent) -> Unit): Pair<CameraPort, DeviceCaps> {
                    resources.own { released++ }
                    throw CameraException(reason, "network")
                }
            })
            assertFalse(port.simulated)
            val wrong = runCatching { port.open(Target.Simulated, UUID.randomUUID()) }
            assertEquals(CameraError.WrongTarget, (wrong.exceptionOrNull() as CameraException).error)
            val failed = runCatching { port.open(Target.WifiEndpoint(""), UUID.randomUUID()) }
            assertEquals(reason, (failed.exceptionOrNull() as CameraException).error)
            assertEquals(1, released)
            assertEquals(CameraError.Disconnected, (runCatching { port.stores() }.exceptionOrNull() as CameraException).error)
        }
    }
}
