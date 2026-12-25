package local.z30.assistant.app

import local.z30.assistant.shoot.AudioInput
import local.z30.assistant.transfer.*
import android.content.Context

object PlatformBindings {
    fun audio(context: Context): AudioInput = local.z30.assistant.shoot.FakeAudio()
    fun runTransfers(context: Context, queue: QueueRunner) {
        queue.launch()
    }
}
