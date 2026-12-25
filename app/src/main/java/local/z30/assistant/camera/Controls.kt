package local.z30.assistant.camera

import local.z30.assistant.camera.model.*
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class Dial(val code: Int, val label: String, val type: Int) {
    ISO(0x500f,"ISO",4), APERTURE(0x5007,"光圈",4), SHUTTER(0x500d,"快门",6),
    EV(0x5010,"曝光补偿",3), WB(0x5005,"白平衡",4);

    val id get() = PropertyId(code.toUShort())
    fun known(v: CameraValue): Boolean = v.dataType.toInt() == type && when (this) {
        ISO -> v.raw in 1L..65534L
        APERTURE -> v.raw in 1L..65534L
        SHUTTER -> v.raw in 1L..9_000_000L
        EV -> v.raw in -32768L..32767L
        WB -> v.raw in 2L..7L && v.raw != 3L
    }

    fun display(v: CameraValue): String {
        if (!known(v)) return "机身值 ${v.raw}"
        val n = v.raw
        return when (this) {
            ISO -> n.toString()
            APERTURE -> "f/" + java.math.BigDecimal.valueOf(n,2).stripTrailingZeros().toPlainString()
            SHUTTER -> if (n < 10000 && 10000L % n == 0L) "1/${10000 / n} s"
                else java.math.BigDecimal.valueOf(n,4).stripTrailingZeros().toPlainString() + " s"
            EV -> String.format(Locale.ROOT,"%+.2f EV", n / 1000.0)
            WB -> when (n.toInt()) { 2 -> "自动"; 4 -> "日光"; 5 -> "荧光"; 6 -> "钨丝灯"; else -> "闪光灯" }
        }
    }
    fun accepts(d: PropertyDescriptor?, value: CameraValue): Boolean {
        if (d == null || d.id != id || !d.writable || !known(d.current) || !known(value)) return false
        if (d.allowed.isNotEmpty()) return value in d.allowed && d.current in d.allowed
        if (this == ISO || this == WB) return false
        val r = d.range ?: return false
        if (!known(r.min) || !known(r.max) || r.step.dataType.toInt() != type || r.step.raw <= 0) return false
        return listOf(d.current, value).all {
            it.raw in r.min.raw..r.max.raw && (it.raw - r.min.raw) % r.step.raw == 0L
        }
    }

    fun options(d: PropertyDescriptor): List<CameraValue> {
        if (!accepts(d,d.current)) return emptyList()
        if (d.allowed.isNotEmpty()) return d.allowed.filter { accepts(d,it) }.distinct()
        val r = d.range ?: return emptyList()
        val steps = (r.max.raw - r.min.raw) / r.step.raw
        if (steps > 65535) return emptyList()
        return List(steps.toInt()+1) { r.min.copy(raw = r.min.raw + it * r.step.raw) }
    }
}

data class ControlCaps(val ops: Set<Int> = emptySet(), val polling: Boolean = false) {
    val focus get() = 0x90c1 in ops
    val nikon get() = 0x9207 in ops
    val shutter get() = nikon || 0x100e in ops
}

suspend fun CameraPort.applyDials(values: Map<Dial, CameraValue>): Map<Dial, WriteResult> {
    val results = linkedMapOf<Dial, WriteResult>()
    for (dial in Dial.entries) {
        val value = values[dial] ?: continue
        currentCoroutineContext().ensureActive()
        val latest = properties().firstOrNull { it.id == dial.id }
        currentCoroutineContext().ensureActive()
        results[dial] = if (dial.accepts(latest, value)) write(dial.id, value)
            else WriteResult.Failed(CameraError.Unsupported)
    }
    return results
}
