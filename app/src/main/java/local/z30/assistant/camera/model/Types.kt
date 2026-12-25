package local.z30.assistant.camera.model

import java.util.UUID

sealed interface Target {
    data class UsbRead(val deviceId: Int, val reconnect: Boolean = false) : Target
    data class UsbControl(val deviceId: Int, val reconnect: Boolean = false) : Target
    data class WifiEndpoint(val address: String, val port: Int = 15740, val networkHandle: Long? = null) : Target
    data object Simulated : Target
}

enum class Backend { Mtp, UsbPtp, PtpIp, Simulated }
enum class Capability { ListFiles, Thumbnail, Download, PartialRead, Delete, Autofocus, Capture, Events }
enum class Support { Unknown, Declared, Verified, Unsupported, Unavailable }
data class Availability(val status: Support, val reason: String? = null)

data class DeviceCaps(
    val epoch: UUID,
    val backend: Backend,
    val model: String,
    val firmware: String?,
    val identityDigest: String?,
    val capabilities: Map<Capability, Availability>,
    val properties: Map<PropertyId, Availability> = emptyMap(),
    val storage: List<Store> = emptyList(),
    val batteryPercent: Int? = null,
    val networkHandle: Long? = null,
    val fallbackReason: String? = null,
    val recognized: Boolean = false,
    val usbDeviceId: Int? = null
) {
    fun availability(feature: Capability) = capabilities[feature] ?: Availability(Support.Unknown)
}

data class ObjectRef(val epoch: UUID, val storageId: UInt, val handle: UInt)
data class Store(val epoch: UUID, val id: UInt, val capacity: Long?, val free: Long?, val writable: Boolean = false)

sealed interface HandleScope {
    data object All : HandleScope
    data object Root : HandleScope
    data class Children(val parentHandle: UInt) : HandleScope {
        init { require(parentHandle != 0u && parentHandle != UInt.MAX_VALUE) }
    }
}

data class RemoteFile(
    val ref: ObjectRef,
    val directory: String,
    val name: String,
    val format: UShort,
    val isProtected: Boolean,
    val size: Long?,
    val width: Int?,
    val height: Int?,
    val captureTimeRaw: String?,
    val fingerprint: String?,
    val groupKey: String?,
    val parent: UInt = 0u,
    val modifiedRaw: String? = null
) {
    init { require(size == null || size >= 0) }
}

enum class LengthSource { ObjectInfo, DataHeader, Platform, Unknown }
data class CopyResult(
    val sourceBytes: Long,
    val sourceDigest: String?,
    val completed: Boolean,
    val lengthSource: LengthSource
)

@JvmInline value class PropertyId(val code: UShort)
data class CameraValue(val dataType: UShort, val raw: Long)
data class PropertyDescriptor(
    val id: PropertyId, val current: CameraValue, val writable: Boolean,
    val allowed: List<CameraValue> = emptyList(), val range: ValueRange? = null,
    val defaultValue: CameraValue? = null
)
data class ValueRange(val min: CameraValue, val max: CameraValue, val step: CameraValue)

data class CaptureRequest(
    val shotId: UUID, val epoch: UUID, val autofocus: Boolean, val before: Set<ObjectRef>
) {
    init { require(before.all { it.epoch == epoch }) }
}

sealed interface CommandResult {
    data object Accepted : CommandResult
    data class Rejected(val code: UShort) : CommandResult
    data object UnknownOutcome : CommandResult
}

sealed interface WriteResult {
    data class Applied(val actual: CameraValue) : WriteResult
    data class Mismatch(val expected: CameraValue, val actual: CameraValue) : WriteResult
    data class Failed(val error: CameraError, val code: UShort? = null) : WriteResult
}

sealed interface CaptureResult {
    data class Confirmed(val files: Set<ObjectRef>) : CaptureResult
    data class Ambiguous(val candidates: Set<ObjectRef>) : CaptureResult
    data class Rejected(val code: UShort) : CaptureResult
    data object UnknownOutcome : CaptureResult
}

data class CameraEvent(val epoch: UUID, val code: UShort, val tid: UInt?, val params: List<UInt>)

enum class CameraError {
    PermissionDenied, NoDevice, Unsupported, NoCard, Busy, AccessDenied,
    Disconnected, Timeout, NoSpace, IntegrityFailed, UnknownOutcome, StaleEpoch, WrongTarget, InvalidFrame, IdentityChanged, NoNetwork, NeedsGateway, InvalidAddress
}

class CameraException(
    val error: CameraError, val step: String, val code: UShort? = null, cause: Throwable? = null
) : Exception("$step: $error", cause)
