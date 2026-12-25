package local.z30.assistant.transfer

import java.io.Closeable
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

interface DataSink : Closeable {
    fun write(bytes: ByteArray, offset: Int, count: Int)
}

// Each transfer attempt owns a fresh target. A descriptor or stream may be leased only once.
abstract class OutputTarget {
    private val claimed = AtomicBoolean()
    protected fun claim() {
        check(claimed.compareAndSet(false, true)) { "Target already claimed" }
    }
    protected abstract fun openStream(): DataSink
    fun stream(): DataSink {
        claim()
        return openStream()
    }
}

interface TransferExecutor {
    suspend fun start(batchId: UUID)
    suspend fun cancel(batchId: UUID)
}
