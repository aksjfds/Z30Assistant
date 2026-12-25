package local.z30.assistant.camera

import java.io.IOException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.UUID
import local.z30.assistant.camera.model.*

data class UsbCandidate(val id: Int, val label: String)
const val LINK_LOST = 0xFFFF

fun digest(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

fun z30Identity(make: String?, model: String?, serial: String?): String? {
    val normalized = model.orEmpty().uppercase().filter { !it.isWhitespace() }.removePrefix("NIKON")
    if (!make.orEmpty().contains("nikon", true) || normalized != "Z30")
        throw CameraException(CameraError.WrongTarget, "deviceInfo")
    val id = serial?.trim()?.takeIf { it.isNotEmpty() && it.any { c -> c != '0' } } ?: return null
    return digest(MessageDigest.getInstance("SHA-256").digest("Nikon Z30:$id".toByteArray()))
}

fun readCaps(epoch: UUID, backend: Backend, firmware: String?, identity: String?,
             stores: List<Store>, ops: Set<Int>, battery: Int? = null): DeviceCaps {
    val features = Capability.entries.associateWith { cap ->
        val supported = when (cap) {
            Capability.ListFiles -> 0x1007 in ops && 0x1008 in ops
            Capability.Thumbnail -> 0x100A in ops
            Capability.Download -> 0x1009 in ops
            Capability.Events -> backend == Backend.PtpIp || backend == Backend.Simulated || 0x90c7 in ops
            Capability.Autofocus -> backend != Backend.Mtp && 0x90c1 in ops
            Capability.Capture -> backend != Backend.Mtp && (0x9207 in ops || 0x100e in ops) &&
                stores.any { it.writable && it.free != 0L }
            else -> false
        }
        when {
            !supported -> Availability(Support.Unavailable, "read-only backend")
            stores.isEmpty() && cap !in setOf(Capability.Events, Capability.Autofocus) -> Availability(Support.Unavailable, "no card")
            else -> Availability(Support.Declared)
        }
    }
    return DeviceCaps(epoch, backend, "Nikon Z30", firmware, identity, features,
        storage = stores, batteryPercent = battery?.takeIf { it in 0..100 })
}

internal fun DeviceCaps.rootRead(): DeviceCaps = copy(
    capabilities = capabilities + (Capability.ListFiles to Availability(Support.Verified))
)

fun Exception.asCameraFailure(step: String): CameraException = when (this) {
    is CameraException -> this
    is java.util.concurrent.CancellationException -> throw this
    is SecurityException -> CameraException(CameraError.PermissionDenied, step, cause = this)
    is SocketTimeoutException -> CameraException(CameraError.Timeout, step, cause = this)
    is IOException -> CameraException(CameraError.Disconnected, step, cause = this)
    else -> CameraException(CameraError.UnknownOutcome, step, cause = this)
}

class EventRouter(private val now: () -> Long) {
    private val recent = mutableMapOf<UInt, Long>()
    private var epoch: UUID? = null

    @Synchronized fun accept(active: UUID, event: CameraEvent): Boolean {
        if (event.epoch != active) return false
        if (active != epoch) {
            recent.clear()
            epoch = active
        }
        val handle = event.params.firstOrNull() ?: return true
        if (event.code.toInt() == 0x4003) recent.remove(handle)
        if (event.code.toInt() != 0x4002) return true
        val time = now()
        recent.entries.removeAll { time - it.value >= 2000 }
        return recent.putIfAbsent(handle, time) == null
    }
}
