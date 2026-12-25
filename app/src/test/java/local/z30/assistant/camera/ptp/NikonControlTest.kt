package local.z30.assistant.camera.ptp

import java.io.*
import java.util.UUID
import kotlinx.coroutines.test.runTest
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import org.junit.Assert.*
import org.junit.Test

class NikonControlTest {
    private val epoch = UUID.randomUUID()
    private class Trace : Wire {
        val ops = mutableListOf<Operation>()
        var fail = false
        override fun exchange(op: Operation,tid: UInt,receive: (ByteArray,Int) -> Unit): Long? {
            ops.add(op)
            if (fail) throw java.net.SocketTimeoutException()
            return null
        }
        override fun close() = Unit
    }
    private fun control(trace: Trace,vararg ops: Int) = NikonControl(TransactionEngine(trace),
        DeviceInfo(ops.toSet(), emptySet(),"Nikon","Z30","",""),epoch)
    private fun request(af: Boolean) = CaptureRequest(UUID.randomUUID(),epoch,af,emptySet())

    @Test fun r04NoStandardFallbackAfterNikonTimeout() {
        val trace = Trace().apply { fail = true }
        val camera = control(trace,0x9207,0x100e)
        val shot = request(true)
        assertThrows(IOException::class.java) { camera.capture(shot) }
        assertThrows(CameraException::class.java) { camera.capture(shot) }
        assertEquals(listOf(0x9207),trace.ops.map { it.code })
        assertEquals(listOf(0xfffffffeu,0u),trace.ops.single().params)
    }

    @Test fun standardAndIndependentFocusNeverInterchange() = runTest {
        val trace = Trace()
        val standard = control(trace,0x100e)
        assertTrue(runCatching { standard.focus() }.isFailure)
        assertTrue(trace.ops.isEmpty())
        standard.capture(request(false))
        assertEquals(listOf(0u,0u),trace.ops.single().params)
        val nikon = control(trace,0x90c1,0x9207)
        nikon.focus()
        nikon.capture(request(false))
        assertEquals(listOf(0x100e,0x90c1,0x9207),trace.ops.map { it.code })
        assertEquals(listOf(UInt.MAX_VALUE,0u),trace.ops.last().params)
    }

    @Test fun invalidShutterSentinelsAndUnknownPropertiesAreBlocked() {
        val shutter = Dial.SHUTTER
        val values = listOf(0L,100L,0xffffffffL,0xfffffffeL).map { CameraValue(6u,it) }
        val d = PropertyDescriptor(shutter.id,values[1],true,values)
        assertEquals(listOf(values[1]), shutter.options(d))
        assertEquals("1/100 s",shutter.display(values[1]))
        val trace = Trace()
        val camera = control(trace,0x1016)
        assertTrue(camera.write(PropertyId(0x5001u), CameraValue(4u,1)) is WriteResult.Failed)
        assertTrue(trace.ops.isEmpty())
    }

    @Test fun descriptorChangedBeforeWriteAndActualValueIsReadBack() {
        var writable = false
        var sent = 0
        val wire = object : Wire {
            override fun exchange(op: Operation, tid: UInt, receive: (ByteArray,Int) -> Unit): Long? {
                if (op.code == 0x1016) {
                    sent++
                    assertArrayEquals(byteArrayOf(-112,1),op.payload)
                    return null
                }
                assertEquals(0x1014,op.code)
                val bytes = byteArrayOf(15,80,4,0,1,100,0,-56,0,2,3,0,100,0,-56,0,-112,1)
                if (!writable) bytes[4] = 0
                receive(bytes,bytes.size)
                return bytes.size.toLong()
            }
            override fun close() = Unit
        }
        val c = NikonControl(TransactionEngine(wire),DeviceInfo(setOf(0x1014,0x1016),
            setOf(0x500f),"Nikon","Z30","",""),epoch)
        assertTrue(c.write(Dial.ISO.id,CameraValue(4u,400)) is WriteResult.Failed)
        writable = true
        assertTrue(c.write(Dial.ISO.id,CameraValue(4u,500)) is WriteResult.Failed)
        assertEquals(0,sent)
        val result = c.write(Dial.ISO.id,CameraValue(4u,400)) as WriteResult.Mismatch
        assertEquals(200L,result.actual.raw)
        assertEquals(1,sent)
    }

    @Test fun usbSignedValueUsesOneCompleteDataContainer() {
        val out = ByteArrayOutputStream()
        val response = byteArrayOf(12,0,0,0,3,0,1,32,8,0,0,0)
        val channel = ByteChannel(response.inputStream(),out) {}
        UsbContainerCodec(channel).exchange(Operation(0x1016,listOf(0x5010u),false,byteArrayOf(-77,-2)),8u) { _,_ -> fail() }
        assertArrayEquals(byteArrayOf(14,0,0,0,2,0,22,16,8,0,0,0,-77,-2),out.toByteArray().copyOfRange(16,30))
    }
}
