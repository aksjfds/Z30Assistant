package local.z30.assistant.transfer

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JpegRangesTest {
    @get:Rule val dir = TemporaryFolder()
    private fun frame(w: Int) = byteArrayOf(-1,-40,-1,-31,0,6,-1,-40,-1,-39,
        -1,-64,0,8,8,0,20,0,w.toByte(),0,-1,-38,0,2,1,-1,0,5,-1,-39)

    @Test fun largestIgnoresNestedThumbnailAndPreservesExactBytes() {
        val raw = dir.newFile()
        raw.writeBytes(ByteArray(65535) + frame(16) + frame(40) + frame(8))
        val choice = checkNotNull(JpegRanges.largest(raw))
        assertEquals(40, choice.width)
        val jpeg = dir.newFile()
        choice.copy(raw, jpeg)
        assertArrayEquals(frame(40), jpeg.readBytes())
    }

    @Test fun truncatedMissingAndCancelledAreNotPreviews() {
        val file = dir.newFile()
        assertNull(JpegRanges.largest(file))
        file.writeBytes(frame(16).dropLast(1).toByteArray())
        assertNull(JpegRanges.largest(file))
        assertThrows(CancellationException::class.java) {
            JpegRanges.largest(file) { throw CancellationException() }
        }
        val owned = PreviewFiles(dir.root)
        val part = owned.newFile()
        owned.close()
        assertFalse(part.exists())
    }
}
