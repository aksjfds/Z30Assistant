package local.z30.assistant.data

import android.content.Context
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import local.z30.assistant.camera.ConnectionHistory
import local.z30.assistant.camera.model.*

internal fun migrations(context: Context,prefix: String = "") = listOf(
    SharedPreferencesMigration(context,prefix+"last_camera",setOf("method","identity")),
    SharedPreferencesMigration(context,prefix+"destination",setOf("location"))
)

private val Context.userSettings by preferencesDataStore(
    name = "user_settings", produceMigrations = { migrations(it) }
)

// The camera API reads synchronously. Hydrate once on IO and serialize writes in user order.
class UserPreferences(context: Context,scope: CoroutineScope,default: String,
    private val store: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> =
        context.applicationContext.userSettings
) : ConnectionHistory {
    val loaded = CompletableDeferred<Unit>()
    private val method = stringPreferencesKey("method")
    private val identity = stringPreferencesKey("identity")
    private val location = stringPreferencesKey("location")
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    val backend = MutableStateFlow<Backend?>(null)
    override val lastMethod get() = backend.value
    @Volatile override var identityDigest: String? = null
        private set
    val folder = MutableStateFlow("")
    val temporary = MutableStateFlow(false)
    val warning = MutableStateFlow("")
    private var changedCamera = false
    private var changedFolder = false

    init {
        scope.launch {
            try {
                val p = store.data.first()
                synchronized(this@UserPreferences) {
                    if (!changedCamera) {
                        backend.value = Backend.entries.find { it.name == p[method] }
                        identityDigest = p[identity]
                    }
                    if (!changedFolder) folder.value = p[location] ?: default
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { warning.value = "无法读取上次设置，请核对保存目录" }
            finally { loaded.complete(Unit) }
            for (write in writes) {
                try { write() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { warning.value = "设置未能持久保存，仅本次有效" }
            }
        }
    }

    @Synchronized override fun remember(device: DeviceCaps) {
        changedCamera = true
        backend.value = device.backend
        identityDigest = device.identityDigest
        writes.trySend {
            store.edit { p ->
                p[method] = device.backend.name
                val id = device.identityDigest
                if (id == null) p.remove(identity) else p[identity] = id
            }
        }
    }

    @Synchronized fun select(value: String, transient: Boolean, reset: Boolean = false) {
        changedFolder = true
        temporary.value = transient
        folder.value = value
        if (!transient) writes.trySend {
            store.edit { p -> if (reset) p.remove(location) else p[location] = value }
        }
    }
}
