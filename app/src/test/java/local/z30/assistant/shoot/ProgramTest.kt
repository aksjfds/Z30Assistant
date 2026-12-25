package local.z30.assistant.shoot

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ProgramTest {
    private class Time : Clock {
        var elapsed = 0L
        var delta = 0L
        override fun monotonicMillis() = elapsed
        override fun wallMillis() = elapsed+delta
    }
    private val time = Time()
    private val silence = ShortArray(320)
    private val pulse = ShortArray(320) { 16000 }
    private val audio = object : AudioInput { override fun frames() = emptyFlow<ShortArray>() }
    private val program = Program(time,audio,{ ZoneOffset.UTC }) { time.elapsed += it }

    @Test fun soundGrantOnlyMatchesOriginalRequest() {
        val epoch = java.util.UUID.randomUUID()
        val plan = Schedule(Tool.Sound)
        val request = SoundRequest(epoch,plan)
        assertTrue(request.matches(epoch,plan,Tool.Sound))
        assertFalse(request.matches(java.util.UUID.randomUUID(),plan,Tool.Sound))
        assertFalse(request.matches(null,plan,Tool.Sound))
        assertFalse(request.matches(epoch,plan,null))
        assertFalse(request.matches(epoch,plan.copy(seconds = 10),Tool.Sound))
    }

    @Test fun validationAndLocalAmbiguity() {
        assertTrue(runCatching { Schedule(Tool.Interval,0) }.isFailure)
        assertTrue(runCatching { Schedule(Tool.Interval,count = 0) }.isFailure)
        assertTrue(runCatching { Schedule(Tool.Interval,Long.MAX_VALUE/1000,3) }.isFailure)
        for (date in listOf("2026-03-08T02:30","2026-11-01T01:30")) {
            val plan = Schedule(Tool.Date,date = LocalDateTime.parse(date),zone = ZoneId.of("America/New_York"))
            assertTrue(runCatching { plan.target(0) }.isFailure)
        }
    }

    @Test fun countdownAndOverrun() = runTest {
        val shots = mutableListOf<Long>()
        val labels = mutableListOf<String>()
        program.run(Schedule(Tool.Timer,2),{ labels += it.status }) { shots += time.elapsed }
        assertEquals(listOf(2000L),shots)
        assertTrue("剩余 1 秒" in labels)
        shots.clear()
        var progress = Progress()
        program.run(Schedule(Tool.Interval,1,5),{ progress = it }) {
            shots += time.elapsed
            time.elapsed += 1500
        }
        assertEquals(listOf(2000L,4000L,6000L),shots)
        assertEquals(2,progress.skipped)
        assertEquals(3,progress.ok)
    }

    @Test fun wallAndZoneChangesStopBeforeShot() = runTest {
        var shots = 0
        val plan = Schedule(Tool.Date,date = LocalDateTime.parse("1970-01-01T00:01"),zone = ZoneOffset.UTC)
        for (wall in listOf(true,false)) {
            var zone: ZoneId = ZoneOffset.UTC
            val changed = Program(time,audio,{ zone }) {
                time.elapsed += it
                if (wall) time.delta += 5000 else zone = ZoneOffset.ofHours(1)
            }
            assertTrue(runCatching { changed.run(plan,{}) { shots++ } }.isFailure)
        }
        assertEquals(0,shots)
        program.run(plan,{}) { shots++ }
        assertEquals(1,shots)
    }

    @Test fun cancelAndConcurrentStart() = runTest {
        val engine = Program(time,audio)
        var calls = 0
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            engine.run(Schedule(Tool.Timer),{}) { calls++ }
        }
        assertTrue(runCatching { engine.run(Schedule(Tool.Interval),{}) { calls++ } }.isFailure)
        task.cancelAndJoin()
        assertEquals(0,calls)
    }

    @Test fun twoClapsAndContinuousNoise() {
        val gate = SoundGate()
        fun feed(samples: ShortArray): Boolean {
            time.elapsed += 20
            return gate.feed(samples,time.elapsed)
        }
        repeat(50) { assertFalse(feed(silence)) }
        assertEquals(-45.0,gate.threshold,0.01)
        assertFalse(feed(pulse))
        assertTrue(feed(pulse))
        repeat(100) { assertFalse(feed(pulse)) }
        repeat(16) { assertFalse(feed(silence)) }
        repeat(2) { assertFalse(feed(pulse)) }
        repeat(40) { assertFalse(feed(silence)) }
        assertFalse(feed(pulse))
        assertTrue(feed(pulse))
        assertTrue(runCatching { repeat(250) { assertFalse(feed(pulse)) } }.exceptionOrNull() is IllegalStateException)
    }

    @Test fun deniedAndInterruptedAudio() = runTest {
        var calls = 0
        var released = false
        val input = object : AudioInput {
            var deny = true
            override fun frames() = flow<ShortArray> {
                if (deny) throw SecurityException()
                try { emit(silence); awaitCancellation() } finally { released = true }
            }
        }
        val engine = Program(time,input)
        val plan = Schedule(Tool.Sound)
        assertTrue(runCatching { engine.run(plan,{}) { calls++ } }.exceptionOrNull() is SecurityException)
        input.deny = false
        launch(start = CoroutineStart.UNDISPATCHED) { engine.run(plan,{}) { calls++ } }.cancelAndJoin()
        assertTrue(released)
        assertEquals(0,calls)
        engine.run(Schedule(Tool.Interval),{}) { calls++ }
        assertEquals(1,calls)
    }

    @Test fun delayedWakeSkipsExpiredSlotsButKeepsCurrentSlot() = runTest {
        for (extra in listOf(12L,2200L,5000L)) {
            time.elapsed = 0
            var first = true
            val delayed = Program(time,audio,{ ZoneOffset.UTC }) {
                time.elapsed += it + if (first) extra else 0L
                first = false
            }
            var p = Progress()
            val shots = mutableListOf<Long>()
            delayed.run(Schedule(Tool.Interval,1,5),{ p = it }) { shots += time.elapsed }
            assertEquals(5,p.skipped+p.ok+p.failed)
            assertEquals(when (extra) {
                12L -> listOf(0L,1012L,2000L,3000L,4000L)
                2200L -> listOf(0L,3200L,4000L)
                else -> listOf(0L)
            },shots)
        }
    }
}
