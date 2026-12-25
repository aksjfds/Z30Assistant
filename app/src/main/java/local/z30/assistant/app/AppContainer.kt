package local.z30.assistant.app

import android.content.Context
import android.os.SystemClock
import androidx.room.Room
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import local.z30.assistant.camera.ConnectionHistory
import local.z30.assistant.camera.model.Backend
import local.z30.assistant.camera.model.DeviceCaps
import local.z30.assistant.camera.CameraFactory
import local.z30.assistant.camera.CameraSessionManager
import local.z30.assistant.camera.model.CameraError
import local.z30.assistant.camera.model.CameraException
import local.z30.assistant.data.AppDb
import local.z30.assistant.shoot.AudioInput
import local.z30.assistant.shoot.Clock
import local.z30.assistant.transfer.TransferExecutor

class AppContainer(context: Context) {
    private val app = context.applicationContext
    val database by lazy { Room.databaseBuilder(app, AppDb::class.java, "z30.db").build() }
    val transfers: TransferExecutor = PlatformBindings.transfers()
    val audio: AudioInput = PlatformBindings.audio()
    val clock: Clock = object : Clock {
        override fun monotonicMillis() = SystemClock.elapsedRealtime()
        override fun wallMillis() = System.currentTimeMillis()
    }
    private val history = object : ConnectionHistory {
        private val prefs = app.getSharedPreferences("last_camera", Context.MODE_PRIVATE)
        override val lastMethod: Backend?
            get() = Backend.entries.find { it.name == prefs.getString("method", null) }

        override val identityDigest get() = prefs.getString("identity", null)

        override fun remember(device: DeviceCaps) {
            prefs.edit().putString("method", device.backend.name)
                .putString("identity", device.identityDigest).apply()
        }
    }
    val sessions = CameraSessionManager(CameraFactory.create(app), history = history, now = clock::monotonicMillis)
}

internal class UnavailableInputs(private val backend: String) : AudioInput, TransferExecutor {
    private fun reject(step: String): Nothing = throw CameraException(CameraError.Unsupported, "$backend.$step")
    override fun frames(): Flow<ShortArray> = flow { reject("audio") }
    override suspend fun start(batchId: UUID): Unit = reject("startTransfer")
    override suspend fun cancel(batchId: UUID): Unit = reject("cancelTransfer")
}
