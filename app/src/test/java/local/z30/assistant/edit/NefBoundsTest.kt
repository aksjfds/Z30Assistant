package local.z30.assistant.edit

import org.junit.Assert.*
import org.junit.Test
import java.nio.*
import java.io.File

class NefBoundsTest {
    @Test fun r09NonSeekableProviderStagesOnceAndCanStop() {
        val source = ByteArray(131073) { it.toByte() }
        fun pipe() = object : java.io.FilterInputStream(source.inputStream()) {
            override fun markSupported() = false
            override fun reset(): Unit = error("not seekable")
            override fun skip(n: Long): Long = error("not seekable")
        }
        val f = File.createTempFile("saf-test",".part")
        try {
            pipe().use { stageReadOnly(it,f) {} }
            assertArrayEquals(source,f.readBytes())
            var reads = 0
            assertThrows(InterruptedException::class.java) {
                pipe().use { stream -> stageReadOnly(stream,f) {
                    if (++reads == 2) throw InterruptedException()
                } }
            }
            assertEquals(65536L,f.length())
        } finally { f.delete() }
    }

    @Test fun endianCyclesAndInvalidRanges() {
        val f = File.createTempFile("nef-test",".nef")
        try {
            for (order in listOf(ByteOrder.BIG_ENDIAN,ByteOrder.LITTLE_ENDIAN)) {
                val marker: Short = if (order == ByteOrder.BIG_ENDIAN) 0x4d4d else 0x4949
                val data = ByteBuffer.allocate(42).order(order)
                    .putShort(marker).putShort(42).putInt(8).putShort(2)
                    .putShort(0x201).putShort(4).putInt(1).putInt(38)
                    .putShort(0x202).putShort(4).putInt(1).putInt(4)
                    .putInt(8).putInt(-1)
                data.put(39,0xd8.toByte())
                f.writeBytes(data.array())
                assertEquals(38L,NefPreviewReader.candidates(f).single().offset)
                for (offset in listOf(4,14,18,30)) {
                    val copy = ByteBuffer.wrap(data.array().clone()).order(order).putInt(offset,-1)
                    f.writeBytes(copy.array())
                    assertTrue(NefPreviewReader.candidates(f).isEmpty())
                }
            }
        } finally { f.delete() }
    }
}
