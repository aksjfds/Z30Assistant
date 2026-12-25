package local.z30.assistant.catalog

import android.graphics.Bitmap
import android.util.LruCache
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*

data class CatalogState(val files: List<MediaEntry> = emptyList(), val scanning: Boolean = false,
                        val online: Boolean = false, val hint: String = "")

class CatalogRepository(private val sessions: CameraSessionManager, private val dao: CatalogDao) {
    private val refresh = MutableStateFlow(0)
    fun reload() { refresh.value++ }
    val state = MutableStateFlow(CatalogState())

    suspend fun observe() {
        sessions.state.combine(refresh) { s, _ -> s }.collectLatest { s ->
            try {
                if (s !is SessionState.Ready) {
                    state.value = CatalogState(dao.cached(), hint = "离线预览")
                    return@collectLatest
                }
                val d = s.device
                if (d.storage.isEmpty()) {
                    state.value = CatalogState(hint = "插入存储卡后刷新", online = true)
                    return@collectLatest
                }
                state.value = CatalogState(scanning = true, online = true)
                val found = mutableListOf<MediaEntry>()
                for (card in d.storage) {
                    val seen = mutableSetOf<UInt>()
                    val pending = ArrayDeque<HandleScope>()
                    pending.add(HandleScope.Root)
                    while (pending.isNotEmpty()) {
                        val handles = sessions.handles(card, pending.removeFirst())
                        for (h in handles.asReversed()) {
                            if (h == 0u || h == UInt.MAX_VALUE || !seen.add(h)) continue
                            val obj = sessions.info(ObjectRef(d.epoch, card.id, h))
                            if (obj.format.toInt() == 0x3001) pending.add(HandleScope.Children(h))
                            else MediaEntry.from(d.identityDigest, obj)?.let(found::add)
                            if (seen.size % 40 == 0) {
                                state.value = CatalogState(found.toList(), true, true)
                                yield()
                            }
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                dao.replace(found)
                state.value = CatalogState(found, online = true,
                    hint = if (found.isEmpty()) "存储卡里没有照片或视频" else "")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { state.value = CatalogState(hint = "读取目录失败，请刷新") }
        }
    }
}

class ThumbnailStore(private val dir: File, private val sessions: CameraSessionManager) {
    private val limit = Semaphore(3)
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    suspend fun load(item: MediaEntry, online: Boolean): Bitmap? = withContext(Dispatchers.IO) {
        limit.withPermit {
            val id = digest(MessageDigest.getInstance("SHA-256").digest((item.key + ":thumb:auto").toByteArray()))
            cache.get(id)?.let { return@withPermit it }
            try {
                dir.mkdirs()
                val path = File(dir, id)
                val bytes = when {
                    path.isFile -> path.readBytes()
                    online -> sessions.thumb(item.ref())
                    else -> null
                } ?: return@withPermit null
                currentCoroutineContext().ensureActive()
                val image = local.z30.assistant.transfer.Images.decode(bytes, 640) ?: return@withPermit null
                cache.put(id, image)
                if (!path.exists()) {
                    path.writeBytes(bytes)
                    val files = dir.listFiles().orEmpty()
                    if (files.size > 512) files.sortedBy { it.lastModified() }.take(64).forEach { it.delete() }
                }
                image
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
    }
}
