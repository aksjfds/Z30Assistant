package local.z30.assistant.transfer

import kotlinx.coroutines.test.runTest
import local.z30.assistant.catalog.*
import org.junit.Assert.*
import org.junit.Test

class PublicationTest {
    private class ProcessStopped : Exception()
    private class Provider(val crash: String) : PublicationTarget {
        var created = 0
        var writes = 0
        var published = 0
        var content = ""
        var stopped = false
        fun boundary(name: String) {
            if (name == crash && !stopped) {
                stopped = true
                throw ProcessStopped()
            }
        }
        override fun create(): String {
            created++
            boundary("create")
            return "content://mock/1"
        }
        override fun write(uri: String) {
            writes++
            content = "verified"
            boundary("copy")
        }
        override fun hash(uri: String): String {
            boundary("verify")
            return content
        }
        override fun finish(uri: String) {
            if (published == 0) published++
            boundary("public")
        }
    }

    @Test fun r06CrashAtEachBoundaryDoesNotReplaceOrOverwrite() = runTest {
        val file = MediaEntry("key","epoch","device",1,1,"DCIM","IMG.JPG","",Kind.JPEG,4,
            12,12,false,null,0x3801)
        for (point in listOf("create","register","copy","verify","public","done")) {
            val target = Provider(point)
            var row = TransferTask.create("batch",0,file,"folder",false)
                .copy(phase = Phase.Publishing, outputHash = "verified")
            val record: suspend (TransferTask) -> Unit = {
                row = it
                target.boundary(if (it.phase == Phase.Done) "done" else "register")
            }
            val interrupted = runCatching { Publication.publish(row, target, record) }.exceptionOrNull()
            assertTrue(interrupted is ProcessStopped)
            val complete = Publication.reconcile(row, target, record)
            assertEquals(1, target.created)
            if (point in setOf("create", "register")) {
                assertFalse(complete)
                assertEquals(0, target.published)
                assertEquals(0, target.writes)
            } else {
                assertTrue(complete)
                assertEquals(1, target.writes)
                assertEquals(1, target.published)
                assertEquals(Phase.Done, row.phase)
                assertTrue(Publication.reconcile(row, target, record))
            }
        }
    }
}
