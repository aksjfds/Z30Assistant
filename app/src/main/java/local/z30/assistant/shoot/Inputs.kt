package local.z30.assistant.shoot

import kotlinx.coroutines.flow.Flow

interface Clock {
    fun monotonicMillis(): Long
    fun wallMillis(): Long
}

interface AudioInput {
    fun clap() {}
    // A collector owns the capture lifetime. Cancellation must release the audio source.
    fun frames(): Flow<ShortArray>
}
