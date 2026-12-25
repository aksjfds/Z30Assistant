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
    val breakCopy: Boolean = false, val latency: Long = 100,
    val lostAck: Boolean = false, val paired: Boolean = false, val burst: Boolean = false,
    val readOnly: Boolean = false, val lensChanged: Boolean = false, val mismatch: Boolean = false,
    val missingThumb: Boolean = false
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
        val cards = if (scenario.noCard) emptyList() else listOf(Store(epoch, 1u, 64L shl 30, 42L shl 30, writable = true))
        return readCaps(epoch, Backend.Simulated, "模拟", scenario.identity, cards,
            setOf(0x1007, 0x1008, 0x1009, 0x100A, 0x90c1, 0x9207), 76).let { device ->
                if (cards.isEmpty()) device else device.rootRead()
            }.also { caps = it }
    }

    var shots = 0
        private set
    var focuses = 0
        private set
    var writes = 0
        private set
    private val newFiles = linkedMapOf<ObjectRef, RemoteFile>()
    private val values = mutableMapOf<Dial,CameraValue>()
    private val tokens = mutableSetOf<UUID>()
    override fun controls() = ControlCaps(setOf(0x90c1,0x9207,0x100e))
    override suspend fun properties(): List<PropertyDescriptor> {
        current()
        return Dial.entries.map { dial ->
            fun value(n: Int) = CameraValue(dial.type.toUShort(), n.toLong())
            val choices = when (dial) {
                Dial.ISO -> listOf(100,200,400,800,1600)
                Dial.APERTURE -> if (scenario.lensChanged) listOf(560,800) else listOf(350,400,560,800)
                Dial.SHUTTER -> listOf(20,40,80,100,200,10000)
                Dial.WB -> listOf(2,4,5,6,7)
                Dial.EV -> emptyList()
            }.map(::value)
            val range = if (dial == Dial.EV) ValueRange(value(-2997),value(2997),value(333)) else null
            val reported = values[dial]?.takeIf { range != null || it in choices }
                ?: choices.firstOrNull() ?: value(0)
            PropertyDescriptor(dial.id, reported, !scenario.readOnly, choices, range)
        }
    }
    override suspend fun write(property: PropertyId, value: CameraValue): WriteResult {
        val dial = Dial.entries.firstOrNull { it.id == property } ?: return WriteResult.Failed(CameraError.Unsupported)
        val desc = properties().single { it.id == property }
        if (!dial.accepts(desc,value)) return WriteResult.Failed(CameraError.Unsupported)
        writes++
        if (!scenario.mismatch) values[dial] = value
        val actual = properties().single { it.id == property }.current
        return if (actual == value) WriteResult.Applied(actual) else WriteResult.Mismatch(value,actual)
    }
    override suspend fun autofocus(): CommandResult {
        current()
        focuses++
        wait(scenario.latency)
        return CommandResult.Accepted
    }
    override suspend fun capture(request: CaptureRequest): CommandResult {
        val d = current()
        if (request.epoch != d.epoch || !tokens.add(request.shotId))
            throw CameraException(CameraError.StaleEpoch,"mock.shot")
        if (d.storage.isEmpty()) throw CameraException(CameraError.NoCard,"mock.shot")
        shots++
        wait(scenario.latency)
        repeat(if (scenario.burst) 2 else 1) { index ->
            val number = shots * 2 + index
            val base = "SHOT_$number"
            for (raw in if (scenario.paired) listOf(false,true) else listOf(false)) {
                val ref = ObjectRef(d.epoch,1u,(3000 + number * 2 + if (raw) 1 else 0).toUInt())
                val name = base + if (raw) ".NEF" else ".JPG"
                newFiles[ref] = RemoteFile(ref,"DCIM/SAMPLES",name,(if (raw) 0xb103 else 0x3801).toUShort(),
                    false,null,640,424,"20260101T120000","mock:${d.epoch}:$name",base)
                repeat(2) { events.tryEmit(CameraEvent(d.epoch,0x4002u,null,listOf(ref.handle))) }
            }
        }
        if (scenario.lostAck) throw java.io.EOFException()
        return CommandResult.Accepted
    }

    fun unplug() {
        val old = current()
        caps = null
        events.tryEmit(CameraEvent(old.epoch, LINK_LOST.toUShort(), null, emptyList()))
    }

    override suspend fun stores() = current().storage
    override suspend fun handles(store: Store, scope: HandleScope): List<UInt> {
        if (store !in stores()) throw CameraException(CameraError.StaleEpoch, "mock.handles")
        if (scope is HandleScope.Children) return emptyList()
        val originals = if (scenario.emptyCard) emptyList() else ScenarioCatalog(store.epoch).handles
        return (originals + newFiles.keys.filter { it.epoch == store.epoch }.map { it.handle }).filterNot { ObjectRef(store.epoch, store.id, it) in removed }
    }

    override suspend fun info(ref: ObjectRef): RemoteFile {
        val device = current()
        if (ref.epoch == device.epoch && ref !in removed) newFiles[ref]?.let { return it }
        if (device.storage.isEmpty() || scenario.emptyCard) throw CameraException(CameraError.NoCard, "mock")
        if (ref in removed) throw CameraException(CameraError.StaleEpoch, "mock.removed")
        return ScenarioCatalog(device.epoch).file(ref)
    }

    override suspend fun thumb(ref: ObjectRef): ByteArray {
        if (scenario.missingThumb) throw CameraException(CameraError.Unsupported, "mock.thumb")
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
