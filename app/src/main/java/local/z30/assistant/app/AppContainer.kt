package local.z30.assistant.app

import android.content.Context
import kotlinx.coroutines.*
import local.z30.assistant.catalog.*
import local.z30.assistant.transfer.*
import android.os.SystemClock
import androidx.room.Room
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

class AppContainer(context: Context) {
    private val app = context.applicationContext
    val database by lazy { Room.databaseBuilder(app, AppDb::class.java, "z30.db").build() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
    val remoteSummary = kotlinx.coroutines.flow.MutableStateFlow<Pair<java.util.UUID,List<local.z30.assistant.camera.model.PropertyDescriptor>>?>(null)
    val shots = local.z30.assistant.camera.ShotCoordinator(sessions)
    val openTransfer = kotlinx.coroutines.flow.MutableStateFlow(false)
    val transfers by lazy { QueueRunner(database.tasks(), sessions, Storage(app), scope) }
    val catalog by lazy { CatalogRepository(sessions, database.catalog()) }
    val thumbs by lazy { ThumbnailStore(app.cacheDir.resolve("thumbs"), sessions) }
    fun runTransfers() = PlatformBindings.runTransfers(app, transfers)
}

internal class UnavailableInputs(private val backend: String) : AudioInput {
    private fun reject(step: String): Nothing = throw CameraException(CameraError.Unsupported, "$backend.$step")
    override fun frames(): Flow<ShortArray> = flow { reject("audio") }
}
