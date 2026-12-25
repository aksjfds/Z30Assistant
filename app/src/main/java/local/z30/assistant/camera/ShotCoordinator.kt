package local.z30.assistant.camera

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import local.z30.assistant.camera.model.*
import local.z30.assistant.catalog.*

class ShotCoordinator(private val sessions: CameraSessionManager) {
    private val occupied = AtomicBoolean()
    private val reviewState = kotlinx.coroutines.flow.MutableStateFlow(false)
    val review: kotlinx.coroutines.flow.StateFlow<Boolean> = reviewState
    var needsReview: Boolean
        get() = reviewState.value
        private set(value) { reviewState.value = value }
    fun acknowledge() { if (!occupied.get()) needsReview = false }

    private suspend fun CameraPort.snapshot(preflight: Boolean = false): Set<ObjectRef> {
        val cards = if (preflight) captureStores() else stores()
        if (preflight && cards.none { it.writable && it.free != 0L }) throw CameraException(CameraError.NoCard,"capture.card")
        return cards.flatMap { card ->
            handles(card, HandleScope.All).filter { it != 0u && it != UInt.MAX_VALUE }
                .map { ObjectRef(card.epoch,card.id,it) }
        }.toSet()
    }

    suspend fun shoot(epoch: UUID, autofocus: Boolean, accepted: () -> Unit = {}): CaptureResult {
        if (!occupied.compareAndSet(false,true)) throw CameraException(CameraError.Busy,"capture")
        var sent = false
        try {
            if (needsReview) throw CameraException(CameraError.UnknownOutcome,"review")
            val id = UUID.randomUUID()
            val result = sessions.remote(epoch) {
                val port = this
                val caps = controls()
                if (!caps.shutter) throw CameraException(CameraError.Unsupported,"capture")
                val exposure = properties().find { it.id == Dial.SHUTTER.id }?.current
                    ?.takeIf(Dial.SHUTTER::known)?.raw ?: 0L
                val before = snapshot(preflight = true)
                coroutineScope {
                    val hints = Channel<Unit>(Channel.CONFLATED)
                    val observer = launch(start = CoroutineStart.UNDISPATCHED) {
                        sessions.events.collect {
                            if (it.epoch == epoch && it.code.toInt() in setOf(0x4002, 0x400d))
                                hints.trySend(Unit)
                        }
                    }
                    try {
                        currentCoroutineContext().ensureActive()
                        val ready = sessions.state.value as? SessionState.Ready
                        if (ready?.device?.epoch != epoch) throw CameraException(CameraError.StaleEpoch,"capture")
                        sent = true
                        when (val reply = port.capture(CaptureRequest(id,epoch,autofocus && caps.nikon,before))) {
                            is CommandResult.Rejected -> CaptureResult.Rejected(reply.code)
                            CommandResult.UnknownOutcome -> CaptureResult.UnknownOutcome
                            CommandResult.Accepted -> {
                                accepted()
                                withTimeoutOrNull(10_000L + (exposure + 9) / 10) {
                                    port.confirm(epoch,before, hints, caps.polling)
                                } ?: CaptureResult.UnknownOutcome
                            }
                        }
                    } finally { observer.cancel(); hints.close() }
                }
            }
            needsReview = result == CaptureResult.UnknownOutcome || result is CaptureResult.Ambiguous
            return result
        } catch (e: Exception) {
            if (!sent) throw e
            needsReview = true
            if (e is CancellationException) throw e
            return CaptureResult.UnknownOutcome
        } finally { occupied.set(false) }
    }

    private suspend fun CameraPort.confirm(epoch: UUID,before: Set<ObjectRef>, hints: Channel<Unit>, poll: Boolean): CaptureResult {
        var interval = 500L
        var remaining = interval
        var previous = emptySet<ObjectRef>()
        var untilPoll = 300L
        while (true) {
            val slice = if (poll) minOf(untilPoll, remaining) else remaining
            val signal = withTimeoutOrNull(slice) { hints.receive() } != null
            if (!signal) {
                remaining -= slice
                untilPoll -= slice
            }
            if (poll && untilPoll <= 0L) {
                untilPoll = 300L
                for (event in pollEvents()) {
                    sessions.route(event)
                    if (event.code.toInt() in setOf(0x4004,0x4005))
                        throw CameraException(CameraError.StaleEpoch, "card")
                }
            }
            if (!signal && remaining > 0) continue
            if ((sessions.state.value as? SessionState.Ready)?.device?.epoch != epoch)
                return CaptureResult.UnknownOutcome
            val now = snapshot()
            if (!now.containsAll(before)) return CaptureResult.UnknownOutcome
            val added = now - before
            // Allow the second member of a RAW + JPEG pair to appear before assigning a shot.
            if (added.isNotEmpty() && added == previous) {
                val files = try { added.mapNotNull { MediaEntry.from(null, info(it)) } }
                    catch (e: CameraException) {
                        if (e.error !in setOf(CameraError.Busy,CameraError.StaleEpoch)) throw e
                        emptyList()
                    }
                if (files.isNotEmpty()) {
                    val groups = PairResolver.groups(files)
                    val refs = files.sortedBy { it.kind }.map { it.ref() }.toSet()
                    return if (refs == added && groups.size == 1 && files.none { it.kind == Kind.VIDEO })
                        CaptureResult.Confirmed(refs) else CaptureResult.Ambiguous(refs)
                }
            }
            previous = added
            interval = minOf(interval * 2,2000L)
            remaining = if (added.isEmpty()) interval else 500L
            if (added.isNotEmpty() && !poll) delay(300)
        }
    }
}
