package local.z30.assistant.camera

import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import local.z30.assistant.transfer.OutputTarget

sealed interface SessionState {
    data object Idle : SessionState
    data class Opening(val epoch: UUID) : SessionState
    data class Ready(val device: DeviceCaps) : SessionState
    data class Retrying(val attempt: Int) : SessionState
    data class Unavailable(val error: CameraError, val step: String = "") : SessionState
}

interface ConnectionHistory {
    val lastMethod: Backend?
    val identityDigest: String? get() = null
    fun remember(device: DeviceCaps)
}

class CameraSessionManager(
    private val port: CameraPort,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val history: ConnectionHistory? = null,
    now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val wait: suspend (Long) -> Unit = { delay(it) }
) {
    val steps = port.steps
    val simulated get() = port.simulated
    val lastMethod get() = history?.lastMethod
    private val changes = MutableStateFlow<SessionState>(SessionState.Idle)
    val state = changes.asStateFlow()
    private val router = EventRouter(now)
    private val notifications = MutableSharedFlow<CameraEvent>(extraBufferCapacity = 32)
    val events = notifications.asSharedFlow()
    // A FIFO mutex gives each command exclusive access, without a second queue of abandoned jobs.
    private val commands = Mutex()
    private val lifecycle = Mutex()
    @Volatile private var intent: UUID? = null
    internal val connectionId get() = intent
    private var destination: Target? = null

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            port.events.collect { route(it) }
        }
    }

    internal suspend fun route(event: CameraEvent) {
        val active = (changes.value as? SessionState.Ready)?.device ?: return
        if (!router.accept(active.epoch, event)) return
        when (event.code.toInt()) {
            LINK_LOST, 0x4004, 0x4005 -> lost(active)
            else -> notifications.tryEmit(event)
        }
    }

    suspend fun usbDevices() = withContext(io) {
        try { port.usbDevices() } catch (e: CameraException) { emptyList() }
    }

    suspend fun open(target: Target): DeviceCaps {
        if (simulated != (target == Target.Simulated)) throw CameraException(CameraError.WrongTarget, "open")
        val ticket = UUID.randomUUID()
        lifecycle.withLock {
            if (intent != null) throw CameraException(CameraError.Busy, "open")
            intent = ticket
            destination = target
        }
        return connect(target, ticket, null, 0)
    }

    // Queue behind any active read. Invalidate all old handles before changing USB ownership.
    suspend fun switchUsb(epoch: UUID): DeviceCaps {
        val ticket = UUID.randomUUID()
        val (target, identity) = commands.withLock {
            lifecycle.withLock {
                val device = active(epoch)
                val read = destination as? Target.UsbRead
                    ?: throw CameraException(CameraError.WrongTarget, "usb.switch")
                val digest = device.identityDigest
                    ?: throw CameraException(CameraError.IdentityChanged, "usb.switch")
                val next = Target.UsbControl(read.deviceId)
                changes.value = SessionState.Opening(UUID.randomUUID())
                intent = ticket
                destination = next
                withContext(NonCancellable + io) { runCatching { port.close() } }
                next to digest
            }
        }
        return connect(target, ticket, identity, 0)
    }

    private suspend fun connect(target: Target, ticket: UUID, expected: String?, attempt: Int): DeviceCaps {
        try {
            return commands.withLock {
                val epoch = UUID.randomUUID()
                lifecycle.withLock {
                    ensureIntent(ticket)
                    if (attempt == 0) changes.value = SessionState.Opening(epoch)
                }
                val opened = withContext(io) { port.open(target, epoch) }
                val device = opened.copy(recognized = opened.identityDigest != null &&
                    opened.identityDigest == history?.identityDigest)
                lifecycle.withLock {
                    ensureIntent(ticket)
                    if (device.epoch != epoch) throw CameraException(CameraError.StaleEpoch, "open")
                    if (expected != null && expected != device.identityDigest)
                        throw CameraException(CameraError.IdentityChanged, "identity")
                    // Only adopt a newly enumerated ID after validating the original camera.
                    destination = when (target) {
                        is Target.UsbRead -> Target.UsbRead(device.usbDeviceId ?: target.deviceId)
                        is Target.UsbControl -> {
                            val id = device.usbDeviceId ?: target.deviceId
                            if (device.backend == Backend.Mtp) Target.UsbRead(id) else Target.UsbControl(id)
                        }
                        else -> target
                    }
                    history?.remember(device)
                    changes.value = SessionState.Ready(device)
                }
                device
            }
        } catch (e: Exception) {
            val failure = if (e is CancellationException) CameraException(CameraError.Disconnected, "cancel")
                          else e.asCameraFailure("open")
            withContext(NonCancellable + io) {
                lifecycle.withLock {
                    if (intent == ticket) {
                        runCatching { port.close() }
                        if (attempt == 0 || attempt == 3 || !retryable(failure.error)) {
                            intent = null
                            changes.value = if (e is CancellationException) SessionState.Idle
                                else SessionState.Unavailable(failure.error, failure.step)
                        }
                    }
                }
            }
            if (e is CancellationException) throw e
            throw failure
        }
    }

    private fun ensureIntent(ticket: UUID) {
        if (intent != ticket) throw CameraException(CameraError.StaleEpoch, "intent")
    }

    private fun retryable(error: CameraError) = error in setOf(
        CameraError.NoDevice, CameraError.NoNetwork, CameraError.Disconnected, CameraError.Timeout
    )

    private suspend fun lost(device: DeviceCaps) {
        val (ticket, target) = lifecycle.withLock {
            if ((changes.value as? SessionState.Ready)?.device?.epoch != device.epoch) return
            val id = intent ?: return
            val target = destination ?: return
            changes.value = SessionState.Retrying(1)
            withContext(NonCancellable + io) { runCatching { port.close() } }
            if (device.identityDigest == null) {
                intent = null
                changes.value = SessionState.Unavailable(CameraError.IdentityChanged, "identity")
                return
            }
            id to when (target) {
                is Target.WifiEndpoint -> target.copy(networkHandle = device.networkHandle)
                is Target.UsbRead -> target.copy(reconnect = true)
                is Target.UsbControl -> target.copy(reconnect = true)
                else -> target
            }
        }
        scope.launch {
            for (attempt in 1..3) {
                lifecycle.withLock {
                    if (intent != ticket) return@launch
                    changes.value = SessionState.Retrying(attempt)
                }
                wait(1000L shl (attempt - 1))
                try {
                    connect(target, ticket, device.identityDigest, attempt)
                    return@launch
                } catch (e: CameraException) {
                    if (!retryable(e.error)) return@launch
                }
            }
        }
    }

    private fun active(epoch: UUID): DeviceCaps {
        val ready = changes.value as? SessionState.Ready
            ?: throw CameraException(CameraError.Disconnected, "reference")
        if (ready.device.epoch != epoch) throw CameraException(CameraError.StaleEpoch, "reference")
        return ready.device
    }

    fun requireCurrent(ref: ObjectRef) = active(ref.epoch)

    private suspend fun <T> read(epoch: UUID, streaming: Boolean = false, action: suspend CameraPort.() -> T): T = commands.withLock {
        val device = active(epoch)
        try {
            val result = withContext(io) { port.action() }
            active(epoch)
            result
        } catch (e: Exception) {
            if (streaming && (e is CancellationException || e is InterruptedException) &&
                device.backend in setOf(Backend.UsbPtp, Backend.PtpIp)) {
                withContext(NonCancellable) { invalidate(epoch, CameraException(CameraError.Disconnected, "cancelled")) }
            }
            val failure = e.asCameraFailure("read")
            if (failure.error in setOf(CameraError.Disconnected, CameraError.Timeout)) lost(device)
            if (failure.error == CameraError.InvalidFrame) invalidate(epoch, failure)
            throw failure
        }
    }

    internal suspend fun <T> remote(epoch: UUID, block: suspend CameraPort.() -> T): T =
        read(epoch) {
            if (active(epoch).backend == Backend.Mtp) throw CameraException(CameraError.Unsupported, "remote.mtp")
            block()
        }

    // Preparation never sends a delete. A backend switch invalidates the entire detail snapshot.
    internal suspend fun prepareDeletion(files: List<RemoteFile>): List<RemoteFile> {
        require(files.isNotEmpty() && files.map { it.ref }.distinct().size == files.size)
        val before = active(files.first().ref.epoch)
        if (before.identityDigest.isNullOrBlank() || files.any { it.ref.epoch != before.epoch })
            throw CameraException(CameraError.IdentityChanged, "delete.device")
        if (before.backend == Backend.Mtp) {
            val after = switchUsb(before.epoch)
            if (after.backend == Backend.Mtp) throw CameraException(CameraError.Unsupported, "delete.readOnly")
            // A handle lookup can disprove identity, but can never establish that the card is unchanged.
            for (old in files) {
                val probe = info(old.ref.copy(epoch = after.epoch))
                if (old.fingerprint == null || probe.copy(ref = old.ref) != old)
                    throw CameraException(CameraError.IdentityChanged, "delete.replaced")
            }
            throw CameraException(CameraError.StaleEpoch, "delete.reselect")
        }
        if (before.backend != Backend.Simulated || !simulated)
            throw CameraException(CameraError.Unsupported, "delete.noCardIdentity")
        return files.map { old ->
            val ref = old.ref
            if (ref.handle == 0u || ref.handle == UInt.MAX_VALUE || old.format.toInt() == 0x3001 ||
                before.storage.none { it.id == ref.storageId } || old.fingerprint.isNullOrBlank())
                throw CameraException(CameraError.Unsupported, "delete.reference")
            val fresh = info(ref)
            if (fresh != old) throw CameraException(CameraError.IdentityChanged, "delete.changed")
            fresh
        }
    }

    internal suspend fun removeSample(snapshot: RemoteFile, guard: DeleteGuard): Boolean =
        read(snapshot.ref.epoch) {
            check(simulated && active(snapshot.ref.epoch).backend == Backend.Simulated)
            val fresh = this.info(snapshot.ref)
            val token = guard.authorize(snapshot, fresh) ?: return@read false
            if (this.deleteOne(token) != CommandResult.Accepted) return@read false
            val card = this.stores().single { it.id == fresh.ref.storageId }
            val absent = runCatching { this.info(fresh.ref) }.exceptionOrNull()
            absent is CameraException && absent.error == CameraError.StaleEpoch &&
                fresh.ref.handle !in this.handles(card, HandleScope.All)
        }

    suspend fun stores(epoch: UUID) = read(epoch) { this.stores() }
    suspend fun handles(store: Store, scope: HandleScope) = read(store.epoch) { this.handles(store, scope) }
    suspend fun info(ref: ObjectRef) = read(ref.epoch) { this.info(ref) }
    suspend fun thumb(ref: ObjectRef) = read(ref.epoch) { this.thumb(ref) }
    suspend fun copyOriginal(ref: ObjectRef, sink: OutputTarget, progress: (Long) -> Unit) =
        read(ref.epoch, streaming = true) { this.copyOriginal(ref, sink, progress) }

    private suspend fun invalidate(epoch: UUID, failure: CameraException) = lifecycle.withLock {
        if ((changes.value as? SessionState.Ready)?.device?.epoch == epoch) {
            intent = null
            changes.value = SessionState.Unavailable(failure.error, failure.step)
            withContext(NonCancellable + io) { port.close() }
        }
    }

    // Closing bypasses the command queue so blocked reads can be interrupted.
    suspend fun close() = withContext(NonCancellable + io) {
        lifecycle.withLock {
            intent = null
            destination = null
            changes.value = SessionState.Idle
            port.close()
        }
    }
}
