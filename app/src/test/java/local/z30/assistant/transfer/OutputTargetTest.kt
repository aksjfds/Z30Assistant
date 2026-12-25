package local.z30.assistant.transfer

import org.junit.Assert.assertThrows
import org.junit.Test

class OutputTargetTest {
    @Test fun closedStreamCannotBeReopenedOrSwitchedToDescriptor() {
        val target = object : OutputTarget() {
            override fun openStream(): DataSink = object : DataSink {
                override fun write(bytes: ByteArray, offset: Int, count: Int) = Unit
                override fun close() = Unit
            }

            fun tryDescriptor() = claim()
        }
        target.stream().close()
        assertThrows(IllegalStateException::class.java) { target.stream() }
        assertThrows(IllegalStateException::class.java) { target.tryDescriptor() }
    }
}
