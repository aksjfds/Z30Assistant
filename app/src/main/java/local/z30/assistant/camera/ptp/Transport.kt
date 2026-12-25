package local.z30.assistant.camera.ptp

import java.io.*
import java.util.UUID
import local.z30.assistant.camera.model.*

class ByteChannel(val input: InputStream, private val output: OutputStream, val shutdown: () -> Unit) : Closeable {
    fun readExactly(n: Int): ByteArray {
        frame(n in 0..1048576)
        val result = ByteArray(n)
        DataInputStream(input).readFully(result)
        return result
    }

    fun writeAll(data: ByteArray) { output.write(data); output.flush() }

    fun transfer(length: Long, receive: (ByteArray, Int) -> Unit) {
        var left = length
        val block = ByteArray(minOf(65536L, left).toInt())
        while (left > 0) {
            val n = input.read(block, 0, minOf(left, block.size.toLong()).toInt())
            if (n <= 0) throw EOFException()
            receive(block, n)
            left -= n
        }
    }
    override fun close() = shutdown()
}

data class Operation(val code: Int, val params: List<UInt> = emptyList(), val input: Boolean = true, val payload: ByteArray? = null) {
    init { require(params.size <= 5); require(payload == null || (!input && code == 0x1016 && payload.size in setOf(2,4))) }
}

interface Wire : Closeable {
    fun exchange(op: Operation, tid: UInt, receive: (ByteArray, Int) -> Unit): Long?
}

private fun response(code: Int) {
    if (code == 0x2001) return
    val error = when (code) {
        0x2005, 0x200a, 0x201d -> CameraError.Unsupported
        0x200f, 0x200d, 0x200e -> CameraError.AccessDenied
        0x2019, 0x201e -> CameraError.Busy
        0x2009 -> CameraError.StaleEpoch
        0x2003, 0x2004 -> CameraError.InvalidFrame
        0x2013 -> CameraError.NoCard
        else -> CameraError.UnknownOutcome
    }
    throw CameraException(error, "response", code.toUShort())
}

class UsbContainerCodec(private val channel: ByteChannel) : Wire {
    override fun exchange(op: Operation, tid: UInt, receive: (ByteArray, Int) -> Unit): Long? {
        channel.writeAll(LeWriter().apply {
            u32((12 + 4 * op.params.size).toUInt())
            u16(1); u16(op.code); u32(tid)
            op.params.forEach { u32(it) }
        }.toByteArray())
        op.payload?.let { bytes ->
            channel.writeAll(LeWriter().apply {
                u32((12 + bytes.size).toUInt()); u16(2); u16(op.code); u32(tid); write(bytes)
            }.toByteArray())
        }
        var length: Long? = null
        while (true) {
            val header = LeReader(channel.readExactly(12))
            val total = header.u32()
            frame(total >= 12u && total != UInt.MAX_VALUE, "usb.length")
            val size = total.toLong() - 12
            val type = header.u16()
            val code = header.u16()
            frame(header.u32() == tid, "usb.tid")
            when (type) {
                2 -> {
                    frame(op.input && length == null && op.code == code)
                    channel.transfer(size, receive)
                    length = size
                }
                3 -> {
                    frame(size <= 20 && size % 4 == 0L)
                    channel.readExactly(size.toInt())
                    response(code)
                    frame(!op.input || length != null)
                    return length
                }
                else -> frame(false, "usb.type")
            }
        }
    }
    override fun close() = channel.close()
}

private data class Header(val type: Int, val length: Long)

private fun ByteChannel.header(): Header {
    while (true) {
        val reader = LeReader(readExactly(8))
        val length = reader.u32().toLong() - 8
        val type = reader.u32().toInt()
        frame(length >= 0)
        if (type != 13 && type != 14) return Header(type, length)
        frame(length == 0L)
        if (type == 13) writeAll(packet(14) {})
    }
}

internal fun packet(type: Int, body: LeWriter.() -> Unit): ByteArray {
    val data = LeWriter().apply(body).toByteArray()
    return LeWriter().apply { u32((8 + data.size).toUInt()); u32(type.toUInt()); write(data) }.toByteArray()
}

internal fun operationPacket(op: Operation, tid: UInt, out: Boolean = false) = packet(6) {
    u32(if (out) 2u else 1u)
    u16(op.code)
    u32(tid)
    op.params.forEach { u32(it) }
}

class PtpIpCodec private constructor(private val cmd: ByteChannel, private val evt: ByteChannel) : Wire {
    companion object {
        fun connect(cmd: ByteChannel, guid: ByteArray, name: String, openEvent: () -> ByteChannel): PtpIpCodec {
            var event: ByteChannel? = null
            try {
                require(guid.size == 16 && name.length <= 255 && '\u0000' !in name)
                cmd.writeAll(packet(1) {
                    write(guid); write(name.toByteArray(Charsets.UTF_16LE)); u16(0); u32(0x10000u)
                })
                val h = cmd.header()
                if (h.type == 5) {
                    frame(h.length == 4L)
                    val reason = LeReader(cmd.readExactly(4)).u32()
                    throw CameraException(CameraError.AccessDenied, "init:$reason")
                }
                frame(h.type == 2 && h.length in 26L..1048576L, "init.ack")
                val ack = LeReader(cmd.readExactly(h.length.toInt()))
                val connection = ack.u32()
                ack.skip(16)
                while (ack.u16() != 0) frame(ack.remaining >= 6, "init.name")
                frame(ack.remaining == 4 && ack.u32() == 0x10000u, "init.version")
                val stream = openEvent()
                event = stream
                stream.writeAll(packet(3) { u32(connection) })
                frame(stream.header() == Header(4, 0L), "event.ack")
                return PtpIpCodec(cmd, stream)
            } catch (e: Exception) {
                runCatching { event?.close() }
                runCatching { cmd.close() }
                throw e
            }
        }
    }

    fun nextEvent(epoch: UUID): CameraEvent {
        val h = evt.header()
        frame(h.type == 8 && h.length in 6L..18L && (h.length - 6) % 4 == 0L)
        val body = LeReader(evt.readExactly(h.length.toInt()))
        return CameraEvent(epoch, body.u16().toUShort(), body.u32(), List(body.remaining / 4) { body.u32() })
    }

    override fun exchange(op: Operation, tid: UInt, receive: (ByteArray, Int) -> Unit): Long? {
        cmd.writeAll(operationPacket(op, tid, out = op.payload != null))
        op.payload?.let { bytes ->
            cmd.writeAll(packet(9) { u32(tid); u32(bytes.size.toUInt()); u32(0u) })
            cmd.writeAll(packet(12) { u32(tid); write(bytes) })
        }
        var started = false
        var ended = false
        var length: Long? = null
        var seen = 0L
        while (true) {
            val h = cmd.header()
            when (h.type) {
                7 -> {
                    frame(h.length in 6L..26L && (h.length - 6) % 4 == 0L)
                    val body = LeReader(cmd.readExactly(h.length.toInt()))
                    val code = body.u16()
                    frame(body.u32() == tid, "ip.response")
                    response(code)
                    frame(!op.input || ended, "ip.incomplete")
                    return length
                }
                9 -> {
                    frame(op.input && !started && h.length == 12L)
                    val body = LeReader(cmd.readExactly(12))
                    frame(body.u32() == tid)
                    length = body.capacity()
                    started = true
                }
                10, 12 -> {
                    frame(started && !ended && h.length >= 4)
                    frame(LeReader(cmd.readExactly(4)).u32() == tid, "ip.data")
                    val n = h.length - 4
                    frame(n <= (length ?: Long.MAX_VALUE) - seen)
                    cmd.transfer(n, receive)
                    seen += n
                    ended = h.type == 12
                    if (ended) frame(length == null || length == seen, "ip.length")
                }
                else -> frame(false, "ip.type")
            }
        }
    }

    override fun close() { try { cmd.close() } finally { evt.close() } }
}
