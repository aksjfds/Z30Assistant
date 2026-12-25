package local.z30.assistant.shoot

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow

class FakeAudio(private val pulse: (Int) -> Boolean = { false }) : AudioInput {
    private var remaining = 0
    override fun clap() { remaining = 3 }
    override fun frames() = flow {
        remaining = 0
        var index = 0
        while (true) {
            delay(20)
            val loud = pulse(index++) || remaining > 0
            if (remaining > 0) remaining--
            emit(ShortArray(320) { if (loud) 16000 else 0 })
        }
    }
}
