package local.z30.assistant.camera

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import org.junit.Assert.*
import org.junit.Test

class RemoteWorkflowTest {
    private val port = FakeCameraPort({ byteArrayOf(1,2) }, Scenario(latency = 0))
    private lateinit var sessions: CameraSessionManager
    private lateinit var coordinator: ShotCoordinator

    private suspend fun TestScope.connect(): DeviceCaps {
        sessions = CameraSessionManager(port, backgroundScope, StandardTestDispatcher(testScheduler))
        coordinator = ShotCoordinator(sessions)
        return sessions.open(Target.Simulated)
    }

    @Test fun commandAcceptanceAloneCannotConfirmAFile() = runTest {
        val backend: CameraPort = port
        val caps = connect()
        val ack: CommandResult = backend.capture(CaptureRequest(java.util.UUID.randomUUID(),caps.epoch,false,emptySet()))
        assertEquals(CommandResult.Accepted,ack)
        assertEquals(1,port.shots)
        sessions.close()
    }

    @Test fun r04ChangedCardAndLateEventsCannotCompleteTheOldShot() = runTest {
        val caps = connect()
        val result = coordinator.shoot(caps.epoch,false) {
            port.events.tryEmit(CameraEvent(caps.epoch,0x4005u,null,listOf(1u)))
        }
        assertEquals(CaptureResult.UnknownOutcome,result)
        delay(2000)
        val again = (sessions.state.value as SessionState.Ready).device
        assertNotEquals(caps.epoch,again.epoch)
        sessions.route(CameraEvent(caps.epoch,0x4002u,null,listOf(3004u)))
        assertTrue(runCatching { coordinator.shoot(again.epoch,false) }.isFailure)
        assertEquals(1,port.shots)
        sessions.close()
    }

    @Test fun interruptedPresetCannotWriteAfterDescriptorRead() = runTest {
        connect()
        var writes = 0
        val cancelled = object : CameraPort by port {
            override suspend fun properties(): List<PropertyDescriptor> {
                val descriptors = port.properties()
                currentCoroutineContext().job.cancel()
                return descriptors
            }
            override suspend fun write(property: PropertyId,value: CameraValue): WriteResult {
                writes++
                return WriteResult.Applied(value)
            }
        }
        val iso = port.properties().first { it.id == Dial.ISO.id }.current
        launch { cancelled.applyDials(mapOf(Dial.ISO to iso)) }.join()
        assertEquals(0,writes)
        sessions.close()
    }

    @Test fun v04ValuesAreCheckedAgainForEachPresetStep() = runTest {
        connect()
        val old = port.properties().first { it.id == Dial.APERTURE.id }
        val aperture = CameraValue(4u,400)
        assertTrue(Dial.APERTURE.accepts(old, aperture))
        port.scenario = Scenario(lensChanged = true)
        val preset = mapOf(Dial.APERTURE to aperture, Dial.ISO to CameraValue(4u,400), Dial.EV to CameraValue(3u,-333))
        val outcomes = port.applyDials(preset)
        assertEquals(listOf(Dial.ISO, Dial.APERTURE, Dial.EV), outcomes.keys.toList())
        assertTrue(outcomes[Dial.APERTURE] is WriteResult.Failed)
        assertTrue(outcomes[Dial.EV] is WriteResult.Applied)
        assertEquals("-0.33 EV", Dial.EV.display(CameraValue(3u,-333)))
        assertEquals(2, port.writes)
        port.scenario = Scenario(readOnly = true)
        assertTrue(port.applyDials(preset).values.all { it is WriteResult.Failed })
        assertEquals(2,port.writes)
        port.scenario = Scenario(mismatch = true)
        val result = port.write(Dial.ISO.id,CameraValue(4u,800)) as WriteResult.Mismatch
        assertEquals(400L,result.actual.raw)
        assertEquals(0,port.shots)
        sessions.close()
    }

    @Test fun noCardDoesNotSendAnything() = runTest {
        port.scenario = Scenario(noCard = true, latency = 0)
        val d = connect()
        val error = runCatching { coordinator.shoot(d.epoch,false) }.exceptionOrNull()
        assertEquals(CameraError.NoCard,(error as CameraException).error)
        assertEquals(0,port.shots)
        sessions.close()
    }

    @Test fun oneTokenAndDuplicateEventsProduceOneRawJpegGroup() = runTest {
        val caps = connect()
        port.scenario = Scenario(paired = true, latency = 100)
        val first = async(start = CoroutineStart.UNDISPATCHED) { coordinator.shoot(caps.epoch,true) }
        val second = runCatching { coordinator.shoot(caps.epoch,true) }.exceptionOrNull()
        assertEquals(CameraError.Busy,(second as CameraException).error)
        val files = (first.await() as CaptureResult.Confirmed).files
        assertEquals(2,files.size)
        assertTrue(port.info(files.first()).name.endsWith(".JPG"))
        port.scenario = Scenario(missingThumb = true)
        repeat(2) { assertTrue(runCatching { sessions.thumb(files.first()) }.isFailure) }
        assertEquals(1,port.shots)
        sessions.close()
    }

    @Test fun ambiguousNeedsExplicitReviewAndAfNeverShoots() = runTest {
        val caps = connect()
        port.autofocus()
        assertEquals(0,port.shots)
        port.scenario = Scenario(burst = true)
        assertTrue(coordinator.shoot(caps.epoch,false) is CaptureResult.Ambiguous)
        assertTrue(coordinator.needsReview)
        assertTrue(runCatching { coordinator.shoot(caps.epoch,false) }.isFailure)
        assertEquals(1,port.shots)
        coordinator.acknowledge()
        assertFalse(coordinator.needsReview)
        sessions.close()
    }

    @Test fun v06LostAckAndLateEventDoNotReplay() = runTest {
        val caps = connect()
        port.scenario = Scenario(lostAck = true)
        assertEquals(CaptureResult.UnknownOutcome,coordinator.shoot(caps.epoch,false))
        port.events.emit(CameraEvent(caps.epoch,0x4002u,null,listOf(3004u)))
        delay(2000)
        assertTrue(coordinator.needsReview)
        assertTrue(runCatching { coordinator.shoot(caps.epoch,true) }.isFailure)
        assertEquals(1,port.shots)
        sessions.close()
    }
}
