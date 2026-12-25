package local.z30.assistant.camera.ptp

import java.io.*
import java.util.UUID
import local.z30.assistant.camera.EventRouter
import local.z30.assistant.camera.model.*
import org.junit.Assert.*
import org.junit.Test

private fun hex(text: String) = text.trim().split(" ").map { it.toInt(16).toByte() }.toByteArray()

private class ScriptedTransport(data: ByteArray, chunk: Int = Int.MAX_VALUE, split: Int = 0) {
    val sent = ByteArrayOutputStream()
    var closed = false
    val channel = ByteChannel(object : ByteArrayInputStream(data) {
        override fun read(bytes: ByteArray, off: Int, len: Int): Int {
            val boundary = if (pos < split) split - pos else len
            return super.read(bytes, off, minOf(len, chunk, boundary))
        }
    }, sent) { closed = true }
}

class FrameVectorTest {
    private val frames = checkNotNull(javaClass.getResourceAsStream("/frames.txt"))
        .bufferedReader().useLines { lines ->
            lines.associate { it.substringBefore(' ') to hex(it.substringAfter(' ')) }
        }
    private fun f(name: String) = frames.getValue(name)
    private val guid = ByteArray(16) { it.toByte() }
    private val get = Operation(0x1009, listOf(0x12345678u))
    private val content = hex("DE AD BE EF")

    @Test fun v01TwoChannelsAndConnectionNumber() {
        val cmd = ScriptedTransport(f("IP_ACK"))
        val evt = ScriptedTransport(f("IP_EVT_ACK"))
        PtpIpCodec.connect(cmd.channel, guid, "Z") { evt.channel }.close()
        assertArrayEquals(f("IP_INIT"), cmd.sent.toByteArray())
        assertArrayEquals(f("IP_EVT_REQ"), evt.sent.toByteArray())
        assertArrayEquals(f("IP_OPEN"), operationPacket(Operation(0x1002, listOf(1u), false), 0u))
        val bad = ScriptedTransport(f("IP_ACK").clone().apply { this[4] = 3 })
        assertThrows(CameraException::class.java) {
            PtpIpCodec.connect(bad.channel, guid, "Z") { error("Unexpected event connection") }
        }
        assertTrue(bad.closed)
    }

    private fun receive(input: ByteArray, chunk: Int = Int.MAX_VALUE, split: Int = 0): ByteArray {
        val ack = f("IP_ACK")
        val cmd = ScriptedTransport(ack + input, chunk, ack.size + split)
        val result = ByteArrayOutputStream()
        PtpIpCodec.connect(cmd.channel, guid, "Z") {
            ScriptedTransport(f("IP_EVT_ACK")).channel
        }.use { codec ->
            codec.exchange(get, 7u) { bytes, n -> result.write(bytes, 0, n) }
        }
        assertArrayEquals(f("IP_INIT") + f("IP_GET"), cmd.sent.toByteArray())
        return result.toByteArray()
    }

    @Test fun v02EverySplitAndUsbParity() {
        val input = f("IP_START") + f("IP_DATA") + f("IP_END") + f("IP_OK")
        assertArrayEquals(content, receive(input, chunk = 1))
        for (index in input.indices) assertArrayEquals(content, receive(input, split = index))
        val usb = ScriptedTransport(f("USB_DATA") + f("USB_OK"), chunk = 1)
        val result = ByteArrayOutputStream()
        UsbContainerCodec(usb.channel).use { it.exchange(get, 7u) { b, n -> result.write(b, 0, n) } }
        assertArrayEquals(f("USB_GET"), usb.sent.toByteArray())
        assertArrayEquals(content, result.toByteArray())
    }

    @Test fun v03RejectMalformedOrIncompleteResults() {
        val denied = assertThrows(CameraException::class.java) { receive(f("IP_DENIED")) }
        assertEquals(CameraError.AccessDenied, denied.error)
        val data = f("IP_DATA")
        val end = f("IP_END")
        val start = f("IP_START")
        val ok = f("IP_OK")
        listOf(
            start + data + end.clone().apply { this[8] = 8 } + ok,
            start.clone().apply { this[12] = 3 } + data + end + ok,
            start.clone().apply { this[0] = 7 },
            start + data + ok,
            start + start
        ).forEach { broken -> assertThrows(CameraException::class.java) { receive(broken) } }
        assertThrows(EOFException::class.java) { receive(start + data + end + ok.copyOf(ok.size - 1)) }
    }

    @Test fun v04PropertyEncodingOnlyNoDispatch() {
        val desc = DatasetCodec.descriptor(hex("0F 50 04 00 01 64 00 C8 00 02 03 00 64 00 C8 00 90 01"))
        assertEquals(100L, desc.defaultValue!!.raw)
        assertEquals(200L, desc.current.raw)
        assertEquals(listOf(100L, 200L, 400L), desc.allowed.map { it.raw })
        assertFalse(desc.allowed.any { it.raw == 500L })
        val request = Operation(0x1016, listOf(desc.id.code.toUInt()), false)
        assertArrayEquals(f("IP_SET_ISO"), operationPacket(request, 8u, out = true))
        assertArrayEquals(hex("90 01"), LeWriter().apply { u16(400) }.toByteArray())
        assertArrayEquals(hex("14 00 00 00 09 00 00 00 08 00 00 00 02 00 00 00 00 00 00 00"),
            packet(9) { u32(8u); u32(2u); u32(0u) })
        assertArrayEquals(hex("0E 00 00 00 0C 00 00 00 08 00 00 00 90 01"),
            packet(12) { u32(8u); u16(400) })
        assertEquals(-333L, LeReader(hex("B3 FE")).value(3).raw)
    }

    @Test fun v04ProductionIpOutputMatchesFixedVector() {
        val ok = f("IP_OK").clone().apply { this[10] = 8 }
        val cmd = ScriptedTransport(f("IP_ACK") + ok)
        val evt = ScriptedTransport(f("IP_EVT_ACK"))
        PtpIpCodec.connect(cmd.channel,guid,"Z") { evt.channel }.use {
            it.exchange(Operation(0x1016,listOf(0x500fu),false,hex("90 01")),8u) { _,_ -> fail() }
        }
        assertArrayEquals(f("IP_INIT") + f("IP_SET_ISO") +
            hex("14 00 00 00 09 00 00 00 08 00 00 00 02 00 00 00 00 00 00 00") +
            hex("0E 00 00 00 0C 00 00 00 08 00 00 00 90 01"), cmd.sent.toByteArray())
    }

    @Test fun v05DuplicateAddedAndTruncatedNikonEvents() {
        val epoch = UUID.randomUUID()
        val bytes = hex("01 00 02 40 78 56 34 12")
        val event = DatasetCodec.nikonEvents(bytes, epoch).single()
        val router = EventRouter { 10L }
        assertEquals(listOf(0x12345678u), event.params)
        assertTrue(router.accept(epoch, event))
        assertFalse(router.accept(epoch, event.copy(tid = 12u)))
        assertFalse(router.accept(UUID.randomUUID(), event))
        assertThrows(CameraException::class.java) {
            DatasetCodec.nikonEvents(bytes.clone().apply { this[0] = 2 }, epoch)
        }
    }

    @Test fun unsignedHandlesAndMalformedArrays() {
        assertEquals(listOf(0x80000001u), DatasetCodec.ids(hex("01 00 00 00 01 00 00 80")))
        assertThrows(CameraException::class.java) { DatasetCodec.ids(hex("FF FF FF FF")) }
        assertThrows(CameraException::class.java) { LeReader(hex("02 41 00")).text() }
    }
}
