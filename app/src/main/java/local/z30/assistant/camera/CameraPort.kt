package local.z30.assistant.camera

import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import local.z30.assistant.transfer.OutputTarget

enum class ConnectStep { UsbPermission, Mtp, UsbPtp, WifiNetwork, Command, Events, Session, Storage }

interface CameraPort {
    val steps: Flow<ConnectStep> get() = emptyFlow()
    val simulated: Boolean
    val events: Flow<CameraEvent>
    fun usbDevices(): List<UsbCandidate> = emptyList()
    suspend fun open(target: Target, epoch: UUID): DeviceCaps
    suspend fun stores(): List<Store>
    suspend fun handles(store: Store, scope: HandleScope): List<UInt>
    suspend fun info(ref: ObjectRef): RemoteFile
    suspend fun thumb(ref: ObjectRef): ByteArray?
    suspend fun copyOriginal(ref: ObjectRef, sink: OutputTarget, progress: (Long) -> Unit): CopyResult
    suspend fun properties(): List<PropertyDescriptor>
    suspend fun write(property: PropertyId, value: CameraValue): WriteResult
    suspend fun autofocus(): CommandResult
    suspend fun capture(request: CaptureRequest): CaptureResult
    suspend fun deleteOne(confirmed: ConfirmedObject): CommandResult
    // Idempotent, including when aborting an in-flight open.
    suspend fun close()
}

// Closed by default: a backend must explicitly opt in to each supported operation.
internal open class UnavailableCameraPort(override val simulated: Boolean) : CameraPort {
    override val events = emptyFlow<CameraEvent>()
    private fun unsupported(step: String): Nothing = throw CameraException(CameraError.Unsupported, step)

    override suspend fun open(target: Target, epoch: UUID): DeviceCaps {
        if (simulated != (target == Target.Simulated)) {
            throw CameraException(CameraError.WrongTarget, "open")
        }
        unsupported("open")
    }

    override suspend fun stores(): List<Store> = unsupported("stores")
    override suspend fun handles(store: Store, scope: HandleScope): List<UInt> = unsupported("handles")
    override suspend fun info(ref: ObjectRef): RemoteFile = unsupported("info")
    override suspend fun thumb(ref: ObjectRef): ByteArray? = unsupported("thumb")
    override suspend fun copyOriginal(ref: ObjectRef, sink: OutputTarget, progress: (Long) -> Unit): CopyResult =
        unsupported("copyOriginal")
    override suspend fun properties(): List<PropertyDescriptor> = unsupported("properties")
    override suspend fun write(property: PropertyId, value: CameraValue): WriteResult = unsupported("write")
    override suspend fun autofocus(): CommandResult = unsupported("autofocus")
    override suspend fun capture(request: CaptureRequest): CaptureResult = unsupported("capture")
    override suspend fun deleteOne(confirmed: ConfirmedObject): CommandResult = unsupported("delete")
    override suspend fun close() = Unit // No connection is ever opened in this implementation.
}

// No public constructor or copy(). M2-5 adds the confirmation and single-use checks.
class DeleteGuard private constructor() {
    class ConfirmedObject private constructor(
        val nonce: UUID, val ref: ObjectRef, val fingerprint: String, val deadlineMillis: Long
    )
}
typealias ConfirmedObject = DeleteGuard.ConfirmedObject
