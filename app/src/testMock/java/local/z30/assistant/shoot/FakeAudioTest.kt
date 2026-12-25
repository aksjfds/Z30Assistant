package local.z30.assistant.shoot

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FakeAudioTest {
    @Test fun scriptedSignals() = runTest {
        suspend fun shots(signal: (Int) -> Boolean): Int {
            val gate = SoundGate()
            var now = 0L
            var fired = 0
            FakeAudio(signal).frames().take(230).collect {
                now += 20
                if (gate.feed(it,now)) fired++
            }
            return fired
        }
        assertEquals(0,shots { false })
        assertEquals(0,shots { it == 60 })
        assertEquals(1,shots { it >= 60 })
        assertEquals(2,shots { it in 60..62 || it in 220..222 })
    }
}
