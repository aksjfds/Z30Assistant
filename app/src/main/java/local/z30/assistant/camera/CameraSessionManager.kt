package local.z30.assistant.camera

import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import local.z30.assistant.camera.model.*

sealed interface SessionState {
    data object Idle : SessionState
    data class Opening(val epoch: UUID) : SessionState
    data class Ready(val device: DeviceCaps) : SessionState
    data class Unavailable(val error: CameraError) : SessionState
}

class CameraSessionManager(private val port: CameraPort) {
    val simulated get() = port.simulated
    private val changes = MutableStateFlow<SessionState>(SessionState.Idle)
    val state = changes.asStateFlow()
    private val opening = Mutex()
    private val closing = Mutex()

    suspend fun open(target: Target): DeviceCaps {
        if (simulated != (target == Target.Simulated)) throw CameraException(CameraError.WrongTarget, "open")
        if (!opening.tryLock()) throw CameraException(CameraError.Busy, "open")
        try {
            val pending = SessionState.Opening(UUID.randomUUID())
            if (!closing.tryLock()) throw CameraException(CameraError.Busy, "open")
            try {
                if (changes.value is SessionState.Ready) throw CameraException(CameraError.Busy, "open")
                changes.value = pending
            } finally {
                closing.unlock()
            }
            try {
                val caps = port.open(target, pending.epoch)
                if (caps.epoch != pending.epoch || !changes.compareAndSet(pending, SessionState.Ready(caps))) {
                    throw CameraException(CameraError.StaleEpoch, "open")
                }
                return caps
            } catch (failure: Exception) {
                val error = (failure as? CameraException)?.error ?: CameraError.Disconnected
                changes.compareAndSet(pending, SessionState.Unavailable(error))
                withContext(NonCancellable) {
                    try {
                        closing.withLock { port.close() }
                    } catch (cleanup: Exception) {
                        failure.addSuppressed(cleanup)
                    }
                }
                throw failure
            }
        } finally {
            opening.unlock()
        }
    }

    fun requireCurrent(ref: ObjectRef): DeviceCaps {
        val ready = changes.value as? SessionState.Ready
            ?: throw CameraException(CameraError.Disconnected, "reference")
        if (ready.device.epoch != ref.epoch) throw CameraException(CameraError.StaleEpoch, "reference")
        return ready.device
    }

    // Invalidate before interrupting I/O. Never wait on the open transaction here.
    suspend fun close() = withContext(NonCancellable) {
        closing.withLock {
            changes.value = SessionState.Idle
            port.close()
        }
    }
}
