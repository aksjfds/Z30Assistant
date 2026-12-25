package local.z30.assistant.transfer

import local.z30.assistant.catalog.*
import org.junit.Assert.*
import org.junit.Test

class QueuePolicyTest {
    private val source = MediaEntry("id","a","camera",1,1,"DCIM","ABC.JPG","20250101120000",
        Kind.JPEG,16,20,32,false,"card:content",0x3801)
    private val task = TransferTask.create("batch", 0, source, "old", false)

    @Test fun r09NotificationDenialAndLocalExportsStayIsolated() {
        assertFalse(QueuePolicy.canNotify(33,false))
        assertTrue(QueuePolicy.canNotify(32,false))
        assertTrue(QueuePolicy.canNotify(36,true))
        val local = task.copy(source = source.copy(key = "local:1"),phase = Phase.Publishing)
        assertNull(QueuePolicy.notificationTask(listOf(local)))
        assertEquals(task,QueuePolicy.notificationTask(listOf(local,task)))
        assertNull(QueuePolicy.notificationTask(listOf(task.copy(cancelled = true))))
    }

    @Test fun reconnectRequiresUniqueReliableSource() {
        val new = source.copy(epoch = "b", handle = 2)
        assertEquals(new, QueuePolicy.rematch(source, listOf(new)))
        assertNull(QueuePolicy.rematch(source, listOf(new, new.copy(handle = 3))))
        assertNull(QueuePolicy.rematch(source, listOf(new.copy(device = "second"))))
        assertNull(QueuePolicy.rematch(source, listOf(new.copy(fingerprint = "otherCard"))))
        assertNull(QueuePolicy.rematch(source.copy(fingerprint = null), listOf(new.copy(fingerprint = null))))
    }

    @Test fun notificationCannotCancelAnExistingRetryOrDifferentBatch() {
        val address = TaskAddress(task.batchId, task.taskId, task.attempt)
        assertTrue(address.actionable(task))
        assertFalse(address.actionable(task.retry()))
        assertFalse(address.actionable(task.copy(batchId = "another")))
        assertFalse(address.actionable(task.next(Phase.Publishing)))
    }

    @Test fun relocationPreservesPublishedOrUncertainObjects() {
        for (phase in listOf(Phase.Verifying, Phase.Publishing, Phase.Done, Phase.NeedsReview, Phase.Copying)) {
            val previous = task.next(phase)
            assertEquals(previous, QueuePolicy.relocate(previous, "new"))
        }
        val updated = QueuePolicy.relocate(task.copy(pauseRequested = true).next(Phase.WaitingPermission), "new")
        assertEquals(Phase.Paused, updated.phase)
        assertNotEquals(task.activeKey, updated.activeKey)
    }

    @Test fun fiveSecondRateSuppressesRegressionAndFrequentUpdates() {
        var now = 0L
        val speed = SpeedWindow { now }
        now = 200
        assertNull(speed.sample(10))
        now = 250
        assertEquals(1000L, speed.sample(250))
        now = 5000
        assertEquals(1000L, speed.sample(5000))
        now = 5250
        assertNull(speed.sample(4900))
        assertEquals(1050L, speed.sample(5500))
        now = 11000
        assertEquals(0L, speed.sample(5750))
    }
}
