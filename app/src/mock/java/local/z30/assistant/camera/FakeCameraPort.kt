package local.z30.assistant.camera

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import local.z30.assistant.transfer.OutputTarget

internal data class Scenario(
    val emptyCard: Boolean = false, val noCard: Boolean = false,
    val failOpen: CameraError? = null, val identity: String = "sample-z30",
    val breakCopy: Boolean = false, val latency: Long = 100
)

internal class ScenarioCatalog(private val epoch: UUID) {
    val handles get() = (1..2000).map { it.toUInt() }

    fun file(ref: ObjectRef): RemoteFile {
        if (ref.epoch != epoch || ref.storageId != 1u || ref.handle !in 1u..2000u)
            throw CameraException(CameraError.StaleEpoch, "mock.info")
        val i = ref.handle.toInt()
        val index = if (i <= 1200) (i + 1) / 2 else i - 600
        val ext = when {
            i <= 1200 && i % 2 == 0 || i > 1900 -> "NEF"
            i in 1801..1900 -> "MOV"
            else -> "JPG"
        }
        val format = when (ext) { "NEF" -> 0xB103; "MOV" -> 0x300D; else -> 0x3801 }
        val base = "SAMPLE_" + index.toString().padStart(4, '0')
        val stamp = LocalDateTime.of(2025, 1, 1, 0, 0).plusMinutes(index * 5L)
        return RemoteFile(ref, "DCIM/SAMPLES", "$base.$ext", format.toUShort(), false,
            null, 640, 424, stamp.format(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")),
            "mock:$i", base)
    }
}

internal class FakeCameraPort(
    private val jpeg: (Int) -> ByteArray,
    var scenario: Scenario = Scenario(),
    private val wait: suspend (Long) -> Unit = { delay(it) }
) : UnavailableCameraPort(true) {
    override val events = MutableSharedFlow<CameraEvent>(extraBufferCapacity = 8)
    @Volatile private var caps: DeviceCaps? = null
    private val removed = java.util.concurrent.ConcurrentHashMap.newKeySet<ObjectRef>()
    private fun current(): DeviceCaps = caps ?: throw CameraException(CameraError.Disconnected, "mock")

    override suspend fun open(target: Target, epoch: UUID): DeviceCaps {
        if (target != Target.Simulated) throw CameraException(CameraError.WrongTarget, "mock")
        wait(scenario.latency)
        scenario.failOpen?.let { throw CameraException(it, "mock") }
        val cards = if (scenario.noCard) emptyList() else listOf(Store(epoch, 1u, 64L shl 30, 42L shl 30))
        return readCaps(epoch, Backend.Simulated, "模拟", scenario.identity, cards,
            setOf(0x1007, 0x1008, 0x1009, 0x100A), 76).let { device ->
                if (cards.isEmpty()) device else device.rootRead()
            }.also { caps = it }
    }

    fun unplug() {
        val old = current()
        caps = null
        events.tryEmit(CameraEvent(old.epoch, LINK_LOST.toUShort(), null, emptyList()))
    }

    override suspend fun stores() = current().storage
    override suspend fun handles(store: Store, scope: HandleScope): List<UInt> {
        if (store !in stores()) throw CameraException(CameraError.StaleEpoch, "mock.handles")
        if (scenario.emptyCard || scope is HandleScope.Children) return emptyList()
        return ScenarioCatalog(store.epoch).handles.filterNot { ObjectRef(store.epoch, store.id, it) in removed }
    }

    override suspend fun info(ref: ObjectRef): RemoteFile {
        val device = current()
        if (device.storage.isEmpty() || scenario.emptyCard) throw CameraException(CameraError.NoCard, "mock")
        if (ref in removed) throw CameraException(CameraError.StaleEpoch, "mock.removed")
        return ScenarioCatalog(device.epoch).file(ref)
    }

    override suspend fun thumb(ref: ObjectRef): ByteArray {
        val index = info(ref).groupKey!!.substringAfter('_').toInt()
        return jpeg(index)
    }

    override suspend fun copyOriginal(ref: ObjectRef, sink: OutputTarget, progress: (Long) -> Unit): CopyResult {
        val file = info(ref)
        // The RAW fixture is a TIFF envelope with an embedded JPEG, never a genuine Nikon RAW.
        val bytes = when {
            file.name.endsWith(".NEF") -> tiff(thumb(ref))
            file.name.endsWith(".MOV") -> throw CameraException(CameraError.Unsupported, "mock.video")
            else -> thumb(ref)
        }
        sink.stream().use { out ->
            val mid = bytes.size / 2
            out.write(bytes, 0, mid)
            progress(mid.toLong())
            if (scenario.breakCopy) {
                unplug()
                throw CameraException(CameraError.Disconnected, "mock.copy")
            }
            info(ref)
            out.write(bytes, mid, bytes.size - mid)
            progress(bytes.size.toLong())
        }
        return CopyResult(bytes.size.toLong(), digest(MessageDigest.getInstance("SHA-256").digest(bytes)),
            true, LengthSource.Platform)
    }

    private fun tiff(image: ByteArray) = ByteBuffer.allocate(38 + image.size).order(ByteOrder.LITTLE_ENDIAN)
        .putShort(0x4949).putShort(42).putInt(8).putShort(2)
        .putShort(0x0201).putShort(4).putInt(1).putInt(38)
        .putShort(0x0202).putShort(4).putInt(1).putInt(image.size)
        .putInt(0).put(image).array()

    override suspend fun deleteOne(confirmed: ConfirmedObject): CommandResult {
        val file = info(confirmed.ref)
        check(!file.isProtected && file.fingerprint == confirmed.fingerprint && confirmed.consume())
        check(removed.add(file.ref))
        return CommandResult.Accepted
    }

    override suspend fun close() { caps = null }
}
