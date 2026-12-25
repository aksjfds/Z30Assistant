package local.z30.assistant.camera.ptp

import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.test.runTest
import local.z30.assistant.camera.model.*
import local.z30.assistant.transfer.DataSink
import local.z30.assistant.transfer.OutputTarget
import org.junit.Assert.*
import org.junit.Test

class TransactionEngineTest {
    private class Fixture : Wire {
        val requests = mutableListOf<Pair<Int, UInt>>()
        var closed = false
        override fun exchange(op: Operation, tid: UInt, receive: (ByteArray, Int) -> Unit): Long? {
            check(!closed)
            requests.add(op.code to tid)
            when (op.code) {
                0x1001 -> {
                    if (tid == 0u) throw CameraException(CameraError.InvalidFrame, "response", 0x2003u)
                    // Empty PTP DeviceInfo, including five empty arrays and four empty strings.
                    receive(ByteArray(35), 35)
                    return 35L
                }
                0x1009 -> {
                    receive(byteArrayOf(1, 2), 2)
                    receive(byteArrayOf(3), 1)
                    return 3L
                }
                else -> return null
            }
        }
        override fun close() { closed = true }
    }

    @Test fun opensSessionAfter2003AndRejectsWriteBeforeDispatch() {
        val fixture = Fixture()
        TransactionEngine(fixture).use {
            it.start()
            assertThrows(IllegalArgumentException::class.java) { it.data(0x1016, 0x500F) }
        }
        assertTrue(fixture.closed)
        assertEquals(listOf(0x1001 to 0u, 0x1002 to 0u, 0x1001 to 1u, 0x1003 to 2u), fixture.requests)
    }

    @Test fun streamToSingleUseSinkAndRejectOverrun() = runTest {
        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        fun target() = object : OutputTarget() {
            override fun openStream() = object : DataSink {
                override fun write(bytes: ByteArray, offset: Int, count: Int) = out.write(bytes, offset, count)
                override fun close() = Unit
            }
        }
        val file = RemoteFile(ObjectRef(UUID.randomUUID(), 1u, 0x80000001u), "", "test.jpg",
            0x3801u, false, 3L, null, null, null, null, null)
        val fixture = Fixture()
        val engine = TransactionEngine(fixture)
        engine.start()
        val result = engine.copy(file, target()) { progress.add(it) }
        assertEquals(3L, result.sourceBytes)
        assertArrayEquals(byteArrayOf(1, 2, 3), out.toByteArray())
        assertEquals(listOf(2L, 3L), progress)
        val error = runCatching { engine.copy(file.copy(size = 2L), target()) {} }.exceptionOrNull()
        assertEquals(CameraError.InvalidFrame, (error as CameraException).error)
        assertTrue(fixture.closed)
    }
}
