package local.z30.assistant.edit

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ExportQueueTest {
    private fun batch(n: Int) = Batch(List(n) {
        Item(Source("content://sample/$it","$it.nef","hash$it",Dimensions(4000,3000).swap(it),it%8+1,true,false))
    },EditRecipe().value(2,20),"hash0",false,false,"album",1)

    @Test fun fullDiskStopsBatchBeforeNextItem() = runTest {
        val original = batch(3)
        var calls = 0
        val result = runBatch(original,{}) {
            if (++calls == 2) throw java.io.IOException("ENOSPC")
            it.copy(status = Outcome.Done,uri = "saved")
        }
        assertEquals(2,calls)
        assertEquals("saved",result.items.first().uri)
        assertEquals(Outcome.Waiting,result.items[1].status)
        assertTrue(result.items[1].reason.contains("空间"))
        assertEquals(original.items.last(),result.items.last())
    }

    @Test fun copiesUseNewNames() {
        val input = batch(1).items.single().source
        assertEquals("0_preview.jpg",input.output(true))
        assertEquals("0_edit.jpg",input.output(false))
        assertEquals("0_edit_3.jpg",local.z30.assistant.transfer.separateName(input.output(false),
            setOf("0_edit.jpg","0_edit_2.jpg")))
    }
    @Test fun retryOnlyFailedAfterRestart() = runTest {
        val start = batch(3)
        val calls = mutableListOf<String>()
        var json = ""
        val partial = runBatch(start,{ json = Json.encodeToString(it) }) {
            calls += it.id
            if (it == start.items[1]) error("damaged")
            it.copy(status = Outcome.Done,uri = "output/${it.id}")
        }
        assertEquals(2,partial.items.count { it.status == Outcome.Done })
        val restored = Json.decodeFromString<Batch>(json)
        val done = runBatch(restored.retry(Outcome.Failed),{}) {
            calls += it.id
            it.copy(status = Outcome.Done,uri = "output/${it.id}")
        }
        assertTrue(done.complete)
        assertEquals(start.items.map { it.id }+start.items[1].id,calls)
        assertEquals(partial.items[0],done.items[0])
        assertEquals(partial.items[2],done.items[2])
        assertTrue(done.items.all { it.source.uri != it.uri })
        assertEquals(start.recipe,done.recipe)
    }
    @Test fun mixedBatchCancellationAndMemory() = runTest {
        val initial = batch(20)
        var saved = initial
        val worker = launch(start = CoroutineStart.UNDISPATCHED) {
            runBatch(initial,{ saved = it }) {
                if (it.id == initial.items[7].id) awaitCancellation()
                it.copy(status = Outcome.Done)
            }
        }
        worker.cancelAndJoin()
        val cancelled = saved.cancel()
        assertEquals(7,cancelled.items.count { it.status == Outcome.Done })
        assertEquals(13,cancelled.items.count { it.status == Outcome.Cancelled })
        var calls = 0
        assertTrue(runBatch(cancelled.retry(Outcome.Cancelled),{}) {
            calls++
            it.copy(status = Outcome.Done)
        }.complete)
        assertEquals(13,calls)
        val original = initial.items.first().source
        assertTrue(original.copy(size = Dimensions(1023,2000)).small)
        assertFalse(original.copy(size = Dimensions(1024,2000)).small)
        assertTrue(feasible(original.size,1L shl 20).isEmpty())
        val choices = feasible(original.size,64L shl 20)
        assertTrue(1 !in choices && 2 in choices)
    }

    @Test fun smallerRetryPersistsOnlyMemoryFailures() = runTest {
        val start = batch(3)
        val partial = runBatch(start,{}) {
            if (it == start.items[1]) throw OutOfMemoryError()
            it.copy(status = Outcome.Done,uri = it.id)
        }
        val next = partial.resizeFailed(2)
        val restored = Json.decodeFromString<Batch>(Json.encodeToString(next))
        assertEquals(2,restored.items[1].scaleOverride)
        assertEquals(Outcome.Waiting,restored.items[1].status)
        assertEquals(partial.items.first(),restored.items.first())
        assertEquals(partial.items.last(),restored.items.last())
        assertTrue(runCatching { partial.resizeFailed(0) }.isFailure)
    }

    @Test fun retryDoesNotResumeUnrelatedWaitingItems() = runTest {
        val start = batch(3)
        val failed = start.items[1].copy(status = Outcome.Failed,memoryFailure = true)
        val mixed = start.copy(items = listOf(start.items[0],failed,start.items[2]))
        assertTrue(mixed.smaller(1024L).isEmpty())
        assertTrue(2 in mixed.smaller(64L shl 20))
        val calls = mutableListOf<String>()
        val end = runBatch(mixed.resizeFailed(2),{}) {
            calls += it.id
            it.copy(status = Outcome.Done)
        }
        assertEquals(listOf(failed.id),calls)
        assertEquals(Outcome.Waiting,end.items.first().status)
        assertEquals(Outcome.Waiting,end.items.last().status)
    }
}
