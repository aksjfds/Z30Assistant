package local.z30.assistant.app

import android.content.Context
import kotlinx.coroutines.*
import local.z30.assistant.catalog.*
import local.z30.assistant.transfer.*
import android.os.SystemClock
import androidx.room.Room
import local.z30.assistant.camera.CameraFactory
import local.z30.assistant.camera.CameraSessionManager
import local.z30.assistant.data.AppDb
import local.z30.assistant.shoot.AudioInput
import local.z30.assistant.shoot.Clock

class AppContainer(context: Context) {
    private val app = context.applicationContext
    val database by lazy { Room.databaseBuilder(app, AppDb::class.java, "z30.db").build() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val audio: AudioInput = PlatformBindings.audio(app)
    val clock: Clock = object : Clock {
        override fun monotonicMillis() = SystemClock.elapsedRealtime()
        override fun wallMillis() = System.currentTimeMillis()
    }
    val program = local.z30.assistant.shoot.Program(clock, audio)
    val history = local.z30.assistant.data.UserPreferences(app,scope,
        if (android.os.Build.VERSION.SDK_INT >= 29) DEFAULT_FOLDER else "")
    val sessions = CameraSessionManager(CameraFactory.create(app), history = history, now = clock::monotonicMillis)
    val remoteSummary = kotlinx.coroutines.flow.MutableStateFlow<Pair<java.util.UUID,List<local.z30.assistant.camera.model.PropertyDescriptor>>?>(null)
    val shots = local.z30.assistant.camera.ShotCoordinator(sessions)
    val openTransfer = kotlinx.coroutines.flow.MutableStateFlow(false)
    val transfers by lazy { QueueRunner(database.tasks(), sessions, Storage(app,history), scope) }
    val catalog by lazy { CatalogRepository(sessions, database.catalog()) }
    val thumbs by lazy { ThumbnailStore(app.cacheDir.resolve("thumbs"), sessions) }
    fun runTransfers() = PlatformBindings.runTransfers(app, transfers)
}
