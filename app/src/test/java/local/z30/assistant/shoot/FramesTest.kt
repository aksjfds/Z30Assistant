package local.z30.assistant.shoot

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class FramesTest {
    @Test fun timelineAndEosBeforePublication() = runTest {
        val times = mutableListOf<Long>()
        var ended = false
        var published = false
        sequenceOutput(30,{ i,t ->
            assertEquals(times.size,i)
            times.add(t)
        },{ ended = true },{ assertTrue(ended); published = true })
        assertTrue(published)
        assertEquals(3_000_000_000L,times.last()+100_000_000L)
        assertTrue(times.zipWithNext().all { (a,b) -> b-a == 100_000_000L })
    }

    @Test fun encoderFailureOrCancellationNeverPublishes() = runTest {
        var published = 0
        for (failure in 0..2) {
            val result = runCatching {
                sequenceOutput(2,{ i,_ ->
                    if (failure == 0) error("codec")
                    if (failure == 1 && i == 1) throw CancellationException()
                },{ error("EOS") },{ published++ })
            }
            assertTrue(result.isFailure)
        }
        assertEquals(0,published)
    }

    @Test fun brightCornersAndChannelMaximum() {
        val image = intArrayOf(-1,0xff110022.toInt(),0,0)
        lighten(image,intArrayOf(0,0x00005500,0,-1),4)
        assertArrayEquals(intArrayOf(-1,0xff115522.toInt(),0xff000000.toInt(),-1),image)
    }

    @Test fun orientationBudgetAndOrder() {
        val p = Photo("1","B",Size(6000,4000),6,"2024","abc")
        assertEquals(Size(4000,6000),p.display)
        val choices = trailSizes(p.display,128L*1024*1024)
        assertTrue(choices.isNotEmpty() && p.display !in choices)
        val ordered = listOf(p,p.copy(name = "A"),p.copy(name = "C",taken = "2023"),
            p.copy(name = "0",taken = null)).sortedWith(photoOrder)
        assertEquals(listOf("C","A","B","0"),ordered.map { it.name })
    }
}
