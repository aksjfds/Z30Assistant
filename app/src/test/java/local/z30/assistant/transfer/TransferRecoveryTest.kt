package local.z30.assistant.transfer

import local.z30.assistant.catalog.*
import org.junit.Assert.*
import org.junit.Test

class TransferRecoveryTest {
    private val source = MediaEntry("item","A","device",1,1,"DCIM","IMG.JPG","20250101",
        Kind.JPEG,12,7,9,false,null,0x3801)
    private val task = TransferTask.create("batch", 0, source, "folder", false)
    private val verified = task.copy(bytes = 12, inputHash = "A", phase = Phase.Verifying)

    @Test fun activeTransferExcludesDeletionUntilTerminal() {
        val t = task.copy(source = source.copy(epoch = java.util.UUID.randomUUID().toString()))
        val ref = t.source.ref()
        assertTrue(t.blocksDeletion(ref))
        assertTrue(t.next(Phase.Copying).blocksDeletion(ref))
        assertFalse(t.next(Phase.Done).blocksDeletion(ref))
        assertFalse(t.blocksDeletion(ref.copy(handle = 2u)))
    }
    @Test fun r05NeverDeduplicateOnMetadataAlone() {
        val done = verified.copy(outputHash = "B").next(Phase.Done)
        assertTrue(PublishRecovery.duplicate(verified, done, "B"))
        assertFalse(PublishRecovery.duplicate(verified.copy(inputHash = "C"), done, "B"))
        assertFalse(PublishRecovery.duplicate(verified, done, "C"))
        assertFalse(PublishRecovery.duplicate(verified.copy(source = source.copy(device = null)), done, "B"))
        assertFalse(PublishRecovery.duplicate(verified.copy(small = true), done, "B"))
        assertFalse(PublishRecovery.duplicate(verified.copy(destination = "different"), done, "B"))
    }

    @Test fun r06CancelledBeforeCrashCannotResumeOrPublish() {
        for (phase in listOf(Phase.Resolving,Phase.Copying,Phase.Verifying))
            assertEquals(Phase.Cancelled,PublishRecovery.afterCrash(verified.copy(phase = phase,cancelled = true)))
        assertEquals(Phase.NeedsReview,PublishRecovery.afterCrash(verified.copy(phase = Phase.Publishing,cancelled = true)))
    }

    @Test fun r06CrashBoundariesNeverRecreateAnUncertainTarget() {
        val intent = verified.copy(phase = Phase.Publishing, outputHash = "A")
        val registered = intent.copy(uri = "content://test/1")
        val states = listOf(task, task.next(Phase.Copying), task.next(Phase.Verifying), verified,
            intent, registered, registered.next(Phase.Done))
        assertEquals(listOf(Phase.WaitingDevice, Phase.WaitingDevice, Phase.WaitingDevice, Phase.Verifying,
            Phase.NeedsReview, Phase.Publishing, Phase.Done), states.map(PublishRecovery::afterCrash))
        assertNull(registered.next(Phase.Done).activeKey)
    }

    @Test fun thirtyMixedTasksKeepDistinctKeysAndTerminalCounts() {
        val rows = (0 until 30).map { i ->
            val item = source.copy(key = "file$i", handle = i.toLong() + 1, kind = Kind.entries[i % 3])
            TransferTask.create("batch", i, item, "folder", false)
        }
        assertEquals(30, rows.map { it.activeKey }.distinct().size)
        val complete = rows.map { it.next(listOf(Phase.Done, Phase.Skipped, Phase.Failed)[it.orderIndex % 3]) }
        assertTrue(complete.all { it.activeKey == null })
        assertEquals(mapOf(Phase.Done to 10, Phase.Skipped to 10, Phase.Failed to 10),
            complete.groupingBy { it.phase }.eachCount())
    }

    @Test fun lengthAndDigestAreIndependent() {
        val big = 1L shl 32
        assertEquals(Phase.Verifying, PublishRecovery.verify(big,big,big,"a","a",true))
        assertEquals(Phase.Failed, PublishRecovery.verify(big,big - 1,big,null,"a",true))
        assertEquals(Phase.Failed, PublishRecovery.verify(big,big,big,"b","a",true))
        assertEquals(Phase.NeedsReview, PublishRecovery.verify(big,big,null,null,"a",false))
    }

    @Test fun r07RetryKeepsPauseAndRejectsStaleActions() {
        val paused = task.copy(pauseRequested = true).next(Phase.WaitingPermission)
        val next = paused.retry()
        assertTrue(next.pauseRequested)
        assertEquals(Phase.Paused, next.phase)
        assertFalse(next.matches(paused))
        assertNotEquals(next.tempName, paused.tempName)
    }

    @Test fun allEightOrientationsHaveDistinctTransforms() {
        assertEquals(8, (1..8).map(Images::orientation).distinct().size)
        assertEquals(90 to true, Images.orientation(5))
        assertEquals(270 to false, Images.orientation(8))
    }
}
