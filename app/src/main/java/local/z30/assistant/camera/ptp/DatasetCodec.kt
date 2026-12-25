package local.z30.assistant.camera.ptp

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import local.z30.assistant.camera.model.*

internal fun frame(valid: Boolean, step: String = "decode") {
    if (!valid) throw CameraException(CameraError.InvalidFrame, step)
}

class LeReader(bytes: ByteArray) {
    private val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val remaining get() = data.remaining()
    fun skip(n: Int) {
        frame(n in 0..remaining)
        data.position(data.position() + n)
    }
    fun u8(): Int { frame(remaining >= 1); return data.get().toInt() and 255 }
    fun u16(): Int { frame(remaining >= 2); return data.short.toInt() and 65535 }
    fun u32(): UInt { frame(remaining >= 4); return data.int.toUInt() }
    fun long(): Long { frame(remaining >= 8); return data.long }
    fun capacity(): Long? = long().also { frame(it >= -1) }.takeIf { it >= 0 }
    fun text(): String {
        val count = u8()
        if (count == 0) return ""
        val chars = CharArray(count - 1) { u16().toChar() }
        frame(u16() == 0)
        return String(chars)
    }
    fun count(width: Int): Int {
        val count = u32().toLong()
        frame(count <= remaining / width && count <= 1_000_000)
        return count.toInt()
    }
    fun codes() = List(count(2)) { u16() }.toSet()
    fun value(type: Int): CameraValue {
        val number = when (type) {
            1 -> u8().toByte().toLong()
            2 -> u8().toLong()
            3 -> u16().toShort().toLong()
            4 -> u16().toLong()
            5 -> u32().toInt().toLong()
            6 -> u32().toLong()
            7, 8 -> long()
            else -> throw CameraException(CameraError.Unsupported, "property.type")
        }
        return CameraValue(type.toUShort(), number)
    }
}

class LeWriter : ByteArrayOutputStream() {
    fun u16(value: Int) { write(value); write(value ushr 8) }
    fun u32(value: UInt) { u16(value.toInt()); u16((value shr 16).toInt()) }
}

data class DeviceInfo(val ops: Set<Int>, val props: Set<Int>, val maker: String, val model: String,
                      val firmware: String, val serial: String)

object DatasetCodec {
    fun device(bytes: ByteArray) = with(LeReader(bytes)) {
        skip(8)
        text()
        skip(2)
        val ops = codes()
        codes()
        val props = codes()
        codes()
        codes()
        DeviceInfo(ops, props, text(), text(), text(), text())
    }

    fun store(bytes: ByteArray, epoch: UUID, id: UInt) = with(LeReader(bytes)) {
        skip(4)
        val writable = u16() == 0
        val result = Store(epoch, id, capacity(), capacity(), writable)
        skip(4)
        text()
        text()
        result
    }

    fun ids(bytes: ByteArray) = with(LeReader(bytes)) {
        List(count(4)) { u32() }.also { frame(remaining == 0) }
    }

    fun info(bytes: ByteArray, ref: ObjectRef) = with(LeReader(bytes)) {
        frame(u32() == ref.storageId, "storageId")
        val format = u16().toUShort()
        val protected = u16() != 0
        val size = u32().takeUnless { it == UInt.MAX_VALUE }?.toLong()
        skip(14)
        val width = u32().toInt().takeIf { it > 0 }
        val height = u32().toInt().takeIf { it > 0 }
        skip(4)
        val parent = u32()
        skip(10)
        val name = safeName(text())
        val stamp = text().ifBlank { null }
        RemoteFile(ref, "", name, format, protected, size, width, height, stamp, null, null, parent,
            if (remaining > 0) text().ifBlank { null } else null)
    }

    fun safeName(raw: String): String {
        val name = raw.substringAfterLast('/').substringAfterLast('\\').filterNot { it.isISOControl() }.trim()
        frame(name.isNotEmpty() && name != "." && name != "..", "filename")
        return name
    }

    fun descriptor(bytes: ByteArray) = with(LeReader(bytes)) {
        val code = PropertyId(u16().toUShort())
        val type = u16()
        val write = u8() == 1
        val initial = value(type)
        val current = value(type)
        val form = u8()
        val range = if (form == 1) ValueRange(value(type), value(type), value(type)) else null
        val options = if (form == 2) List(u16()) { value(type) } else emptyList()
        frame(remaining == 0 && form in 0..2, "property.form")
        PropertyDescriptor(code, current, write && (range != null || options.isNotEmpty()), options, range, initial)
    }

    fun nikonEvents(bytes: ByteArray, epoch: UUID) = with(LeReader(bytes)) {
        val n = u16()
        frame(remaining >= n * 6)
        List(n) { CameraEvent(epoch, u16().toUShort(), null, listOf(u32())) }
    }
}
