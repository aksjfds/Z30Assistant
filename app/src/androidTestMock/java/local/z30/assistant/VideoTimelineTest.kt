package local.z30.assistant

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*
import local.z30.assistant.shoot.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class VideoTimelineTest {
    // Run only on a device with a compatible surface AVC encoder.
    @Test fun thirtyFramesProduceOneSilentThreeSecondTrack() = runBlocking {
        val encoders = encoders()
        assumeTrue(encoders.isNotEmpty())
        val (size,codec) = encoders.entries.first()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("timeline-",".mp4",context.cacheDir)
        val image = Bitmap.createBitmap(size.width,size.height,Bitmap.Config.ARGB_8888)
        val extractor = MediaExtractor()
        val writer = Avc(size,currentCoroutineContext().job)
        try {
            writer.open(file,codec)
            sequenceOutput(30,{ i,ns ->
                image.eraseColor(android.graphics.Color.rgb(i*8,0,0))
                writer.append(image,ns)
            },writer::finish,{
                extractor.setDataSource(file.absolutePath)
                assertEquals(1,extractor.trackCount)
                val track = extractor.getTrackFormat(0)
                assertEquals("video/avc",track.getString(MediaFormat.KEY_MIME))
                assertEquals(size.width,track.getInteger(MediaFormat.KEY_WIDTH))
                assertEquals(size.height,track.getInteger(MediaFormat.KEY_HEIGHT))
                extractor.selectTrack(0)
                val first = extractor.sampleTime
                repeat(30) {
                    assertEquals(it*100000L,extractor.sampleTime-first)
                    extractor.advance()
                }
                assertEquals(-1L,extractor.sampleTime)
                assertTrue(track.getLong(MediaFormat.KEY_DURATION) in 2_900_000L..3_100_000L)
            })
        } finally {
            extractor.release()
            writer.close()
            image.recycle()
            file.delete()
        }
    }
}
