package local.z30.assistant.edit

import org.junit.Assert.*
import org.junit.Test
import java.nio.*
import java.io.File

class NefBoundsTest {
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
