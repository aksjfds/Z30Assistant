package local.z30.assistant.shoot

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class Microphone(private val context: Context) : AudioInput {
    override fun frames() = flow {
        fun permission() {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                throw SecurityException()
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw SecurityException()
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val min = AudioRecord.getMinBufferSize(16000,mono,pcm)
        check(min > 0) { "设备不支持麦克风采样" }
        val audio = AudioRecord(MediaRecorder.AudioSource.MIC,16000,mono,pcm,maxOf(min,2560))
        try {
            audio.startRecording()
            while (currentCoroutineContext().isActive) {
                permission()
                val frame = ShortArray(320)
                check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING &&
                    audio.read(frame,0,320) == 320) { "录音中断" }
                permission()
                emit(frame)
            }
        } finally {
            try { if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() }
            finally { audio.release() }
        }
    }.flowOn(Dispatchers.IO).buffer(0)
}
