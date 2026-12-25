package local.z30.assistant

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import local.z30.assistant.camera.model.Backend
import local.z30.assistant.data.*
import local.z30.assistant.transfer.Storage
import org.junit.Assert.*
import org.junit.Test

class PreferencesFlowTest {
    @Test fun migratedSettingsSurviveTransientFolderAndRestart() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = UUID.randomUUID().toString()
        val dir = File(context.cacheDir,prefix).apply { mkdirs() }
        val file = File(dir,"test.preferences_pb")
        val camera = context.getSharedPreferences(prefix+"last_camera",0)
        val dest = context.getSharedPreferences(prefix+"destination",0)
        val missing = "content://local.invalid/tree/absent"
        try {
            camera.edit().putString("method","Mtp").putString("identity","fixture").commit()
            dest.edit().putString("location",missing).commit()
            repeat(2) { round ->
                val job = SupervisorJob()
                val scope = CoroutineScope(job+Dispatchers.IO)
                try {
                    val store = PreferenceDataStoreFactory.create(
                        migrations = migrations(context,prefix),scope = scope,produceFile = { file })
                    val settings = UserPreferences(context,scope,"default",store)
                    withTimeout(5000) { settings.loaded.await() }
                    assertEquals(Backend.Mtp,settings.lastMethod)
                    assertEquals("fixture",settings.identityDigest)
                    assertEquals(missing,settings.folder.value)
                    assertFalse(Storage(context,settings).writable(missing))
                    settings.select("temporary",true)
                    assertEquals("temporary",settings.folder.value)
                    assertEquals(missing,store.data.first()[stringPreferencesKey("location")])
                    if (round == 1) {
                        settings.select("default",false,true)
                        withTimeout(5000) { store.data.first { it[stringPreferencesKey("location")] == null } }
                    }
                } finally { job.cancelAndJoin() }
            }
        } finally {
            context.deleteSharedPreferences(prefix+"last_camera")
            context.deleteSharedPreferences(prefix+"destination")
            dir.deleteRecursively()
        }
        Unit
    }
}
