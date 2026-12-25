package local.z30.assistant.camera

import android.content.Context
import android.util.Base64
import java.io.Closeable
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import local.z30.assistant.camera.network.*
import local.z30.assistant.camera.ptp.*
import local.z30.assistant.camera.usb.*
import local.z30.assistant.transfer.OutputTarget

object CameraFactory {
    fun create(context: Context): CameraPort = RealCameraPort(AndroidLinks(context.applicationContext))
    internal fun createPort(links: Links): CameraPort = RealCameraPort(links)
}

internal interface Links {
    fun devices(): List<UsbCandidate>
    suspend fun connect(target: Target, epoch: UUID, resources: Resources,
                        emit: (CameraEvent) -> Unit): Pair<CameraPort, DeviceCaps>
}

internal class Resources(val step: (ConnectStep) -> Unit = {}) : Closeable {
    private val actions = mutableListOf<() -> Unit>()
    private var closed = false
    @Synchronized fun own(release: () -> Unit) {
        if (closed) {
            release()
            throw CameraException(CameraError.Disconnected, "closed")
        }
        actions.add(release)
    }
    override fun close() {
        val pending = synchronized(this) {
            closed = true
            actions.reversed().also { actions.clear() }
        }
        pending.forEach { runCatching { it() } }
    }
}

internal class RealCameraPort(private val links: Links) : UnavailableCameraPort(false) {
    override val steps = kotlinx.coroutines.flow.MutableStateFlow(ConnectStep.Session)
    override val events = MutableSharedFlow<CameraEvent>(extraBufferCapacity = 64)
    @Volatile private var owner: Resources? = null
    @Volatile private var current: CameraPort? = null
    private fun active() = current ?: throw CameraException(CameraError.Disconnected, "backend")
    override fun usbDevices() = links.devices()

    override suspend fun open(target: Target, epoch: UUID): DeviceCaps {
        if (target == Target.Simulated) throw CameraException(CameraError.WrongTarget, "real")
        lateinit var lease: Resources
        lease = Resources { step ->
            synchronized(this) { if (owner === lease) steps.value = step }
        }
        synchronized(this) {
            if (owner != null) throw CameraException(CameraError.Busy, "backend")
            owner = lease
        }
        try {
            val (backend, caps) = links.connect(target, epoch, lease) { event ->
                if (owner === lease) events.tryEmit(event)
            }
            synchronized(this) {
                if (owner !== lease) throw CameraException(CameraError.StaleEpoch, "backend")
                current = backend
            }
            return caps
        } catch (e: Exception) {
            synchronized(this) {
                if (owner === lease) {
                    current = null
                    owner = null
                }
            }
            lease.close()
            throw e.asCameraFailure("connection")
        }
    }

    override suspend fun captureStores() = active().captureStores()
    override fun controls() = active().controls()
    override suspend fun pollEvents() = active().pollEvents()
    override suspend fun properties() = active().properties()
    override suspend fun write(property: PropertyId, value: CameraValue) = active().write(property, value)
    override suspend fun autofocus() = active().autofocus()
    override suspend fun capture(request: CaptureRequest) = active().capture(request)
    override suspend fun stores() = active().stores()
    override suspend fun handles(store: Store, scope: HandleScope) = active().handles(store, scope)
    override suspend fun info(ref: ObjectRef) = active().info(ref)
    override suspend fun thumb(ref: ObjectRef) = active().thumb(ref)
    override suspend fun copyOriginal(ref: ObjectRef, sink: OutputTarget, progress: (Long) -> Unit) =
        active().copyOriginal(ref, sink, progress)

    override suspend fun close() {
        synchronized(this) {
            current = null
            owner.also { owner = null }
        }?.close()
    }
}

internal suspend fun chooseUsb(
    target: Target, epoch: UUID, resources: Resources,
    mtp: () -> CameraPort, raw: () -> CameraPort
): Pair<CameraPort, DeviceCaps> {
    val preferMtp = target is Target.UsbRead
    val factories = if (preferMtp) listOf(mtp, raw) else listOf(raw, mtp)
    var previous: CameraException? = null
    for ((index, build) in factories.withIndex()) {
        val lease = Resources()
        resources.own { lease.close() }
        try {
            val backend = build()
            lease.own { runBlocking { backend.close() } }
            val caps = backend.open(target, epoch)
            return backend to caps.copy(fallbackReason = previous?.let { "${it.step} · ${it.error}" })
        } catch (e: Exception) {
            lease.close()
            val error = e.asCameraFailure("usb")
            if (index == 1 || error.error in setOf(CameraError.PermissionDenied, CameraError.WrongTarget,
                    CameraError.NoDevice, CameraError.AccessDenied, CameraError.Disconnected)) {
                previous?.let {
                    throw CameraException(error.error, "${it.step} → ${error.step}", error.code, error)
                        .apply { addSuppressed(it) }
                }
                throw error
            }
            previous = error
        }
    }
    error("USB factory list is empty")
}

private class AndroidLinks(private val context: Context) : Links {
    private val usb = UsbPermissionBroker(context)
    private val prefs = context.getSharedPreferences("initiator", Context.MODE_PRIVATE)
    override fun devices() = usb.candidates()
    private fun guid(): ByteArray {
        val saved = prefs.getString("guid", null)
        if (saved != null) return Base64.decode(saved, Base64.NO_WRAP)
        val value = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString("guid", Base64.encodeToString(value, Base64.NO_WRAP)).apply()
        return value
    }

    override suspend fun connect(target: Target, epoch: UUID, resources: Resources,
                                 emit: (CameraEvent) -> Unit): Pair<CameraPort, DeviceCaps> {
        val lost = { emit(CameraEvent(epoch, LINK_LOST.toUShort(), null, emptyList())) }
        if (target is Target.WifiEndpoint) {
            require(target.port == 15740)
            resources.step(ConnectStep.WifiNetwork)
            val (network, ip) = WifiNetworkSelector(context).select(target.address, target.networkHandle,
                resources::own, lost)
            resources.step(ConnectStep.Command)
            val command = BoundSocketChannel.open(network, ip, resources::own)
            lateinit var eventSocket: java.net.Socket
            val wire = PtpIpCodec.connect(BoundSocketChannel.channel(command), guid(), "Z30Assistant") {
                resources.step(ConnectStep.Events)
                eventSocket = BoundSocketChannel.open(network, ip, resources::own)
                BoundSocketChannel.channel(eventSocket)
            }
            command.soTimeout = 5000
            eventSocket.soTimeout = 0
            resources.step(ConnectStep.Session)
            val engine = TransactionEngine(wire)
            resources.own { engine.close() }
            val backend = PtpOperations(engine, Backend.PtpIp, resources.step)
            val caps = backend.open(target, epoch).copy(networkHandle = network.networkHandle)
            command.soTimeout = 30000
            val reader = CoroutineScope(Dispatchers.IO).launch {
                try {
                    while (isActive) emit(wire.nextEvent(epoch))
                } catch (_: Exception) {
                    if (isActive) lost()
                }
            }
            resources.own { reader.cancel() }
            return backend to caps
        }
        val id = when (target) {
            is Target.UsbRead -> target.deviceId
            is Target.UsbControl -> target.deviceId
            else -> throw CameraException(CameraError.WrongTarget, "usb")
        }
        resources.step(ConnectStep.UsbPermission)
        val reconnect = (target is Target.UsbRead && target.reconnect) ||
            (target is Target.UsbControl && target.reconnect)
        val (manager, device) = usb.attach(id, reconnect, resources::own, lost)
        val (port, caps) = chooseUsb(target, epoch, resources,
            mtp = {
                resources.step(ConnectStep.Mtp)
                MtpReadPort(manager, device, resources.step)
            },
            raw = {
                resources.step(ConnectStep.UsbPtp)
                val wire = UsbContainerCodec(UsbBulkChannel.open(manager, device))
                PtpOperations(TransactionEngine(wire), Backend.UsbPtp, resources.step)
            })
        return port to caps.copy(usbDeviceId = device.deviceId)
    }
}
