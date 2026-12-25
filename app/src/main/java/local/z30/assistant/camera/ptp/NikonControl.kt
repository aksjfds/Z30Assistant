package local.z30.assistant.camera.ptp

import java.util.UUID
import kotlinx.coroutines.*
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*

internal class NikonControl(private val engine: TransactionEngine, info: DeviceInfo, private val epoch: UUID) {
    val caps = ControlCaps(info.ops, 0x90c7 in info.ops)
    private val used = mutableSetOf<UUID>()
    private val supported by lazy {
        val codes = info.props.toMutableSet()
        // Vendor supplements are optional. Only discard complete error responses or malformed datasets.
        for (op in listOf(0x90ca, 0x9439)) {
            if (op !in caps.ops) continue
            val data = try {
                if (op == 0x90ca) engine.data(op) else engine.data(op, 0x0d)
            } catch (e: CameraException) {
                if (e.code == null || e.error == CameraError.InvalidFrame) throw e
                continue
            }
            try {
                codes += if (op == 0x90ca) LeReader(data).codes()
                    else DatasetCodec.ids(data).filter { it <= 65535u }.map { it.toInt() }
            } catch (_: CameraException) { /* Keep DeviceInfo. */ }
        }
        Dial.entries.filter { it.code in codes }
    }

    private fun describe(dial: Dial): PropertyDescriptor? {
        if (0x1014 !in caps.ops || dial !in supported) return null
        return try {
            val d = DatasetCodec.descriptor(engine.data(0x1014, dial.code.toLong()))
            frame(d.id == dial.id, "property.id")
            d.copy(writable = d.writable && 0x1016 in caps.ops && dial.accepts(d,d.current))
        } catch (e: CameraException) {
            if (e.error == CameraError.Unsupported || (e.code != null && e.error != CameraError.InvalidFrame)) null
            else throw e
        }
    }

    fun properties() = Dial.entries.mapNotNull(::describe)

    fun write(id: PropertyId, value: CameraValue): WriteResult {
        val dial = Dial.entries.find { it.id == id } ?: return WriteResult.Failed(CameraError.Unsupported)
        if (!dial.accepts(describe(dial), value)) return WriteResult.Failed(CameraError.Unsupported)
        val data = LeWriter().apply {
            if (dial.type == 6) u32(value.raw.toUInt()) else u16(value.raw.toInt())
        }.toByteArray()
        try {
            engine.command(Operation(0x1016, listOf(dial.code.toUInt()), false, data))
        } catch (e: CameraException) {
            if (e.code == null || e.error == CameraError.InvalidFrame) throw e
            return WriteResult.Failed(e.error,e.code)
        }
        val actual = describe(dial)?.current ?: return WriteResult.Failed(CameraError.UnknownOutcome)
        return if (actual == value) WriteResult.Applied(actual) else WriteResult.Mismatch(value,actual)
    }

    private fun send(op: Operation): CommandResult {
        try { engine.command(op) }
        catch (e: CameraException) {
            if (e.error == CameraError.InvalidFrame || e.code == null) throw e
            if (e.error == CameraError.UnknownOutcome &&
                e.code.toInt() !in setOf(0x200c,0x201c,0xa002,0xa004)) return CommandResult.UnknownOutcome
            return CommandResult.Rejected(e.code)
        }
        return CommandResult.Accepted
    }

    suspend fun focus(): CommandResult {
        if (!caps.focus) throw CameraException(CameraError.Unsupported,"af")
        val start = send(Operation(0x90c1, input = false))
        if (start != CommandResult.Accepted || 0x90c8 !in caps.ops) return start
        return withTimeoutOrNull(5000L) {
            repeat(50) {
                delay(100)
                val r = send(Operation(0x90c8, input = false))
                if (r !is CommandResult.Rejected || r.code.toInt() != 0x2019) return@withTimeoutOrNull r
            }
            CommandResult.UnknownOutcome
        } ?: CommandResult.UnknownOutcome
    }

    fun capture(request: CaptureRequest): CommandResult {
        if (request.epoch != epoch || !used.add(request.shotId))
            throw CameraException(CameraError.StaleEpoch, "shot")
        // Nikon card capture (development plan 4.7). Never re-dispatch via the standard path.
        val op = when {
            caps.nikon -> Operation(0x9207, listOf(if (request.autofocus) 0xfffffffeu else UInt.MAX_VALUE,0u), false)
            0x100e in caps.ops -> Operation(0x100e, listOf(0u,0u), false)
            else -> throw CameraException(CameraError.Unsupported,"capture")
        }
        return send(op)
    }

    fun events(): List<CameraEvent> {
        if (!caps.polling) return emptyList()
        val data = try { engine.data(0x90c7) } catch (e: CameraException) {
            if (e.code == null || e.error == CameraError.InvalidFrame) throw e
            return emptyList()
        }
        return DatasetCodec.nikonEvents(data, epoch)
    }
}
