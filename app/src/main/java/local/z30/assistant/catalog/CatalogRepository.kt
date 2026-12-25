package local.z30.assistant.catalog

import android.graphics.Bitmap
import android.util.LruCache
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import local.z30.assistant.transfer.Images
import kotlinx.coroutines.sync.withPermit
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*

data class CatalogState(val files: List<MediaEntry> = emptyList(), val scanning: Boolean = false,
                        val online: Boolean = false, val hint: String = "")

class CatalogRepository(private val sessions: CameraSessionManager, private val dao: CatalogDao) {
    @Volatile var priority: Set<Long> = emptySet()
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
                val previous = state.value.files.filter { it.epoch == d.epoch.toString() }
                state.value = CatalogState(previous,scanning = true, online = true)
                val found = mutableListOf<MediaEntry>()
                for (card in d.storage) {
                    val seen = mutableSetOf<UInt>()
                    val pending = ArrayDeque<HandleScope>()
                    pending.add(HandleScope.Root)
                    while (pending.isNotEmpty()) {
                        val handles = sessions.handles(card, pending.removeFirst())
                        val preferred = priority
                        val ordered = handles.asReversed().sortedByDescending { it.toLong() in preferred }
                        for (h in ordered) {
                            if (h == 0u || h == UInt.MAX_VALUE || !seen.add(h)) continue
                            val obj = sessions.info(ObjectRef(d.epoch, card.id, h))
                            if (obj.format.toInt() == 0x3001) pending.add(HandleScope.Children(h))
                            else MediaEntry.from(d.identityDigest, obj)?.let(found::add)
                            if (seen.size % 40 == 0) {
                                val loaded = found.mapTo(hashSetOf()) { it.key }
                                state.value = CatalogState(found + previous.filterNot { it.key in loaded }, true, true)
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

internal fun trimThumbnails(dir: File, budget: Long = 256L * 1024 * 1024) {
    val files = dir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".part") }
    var size = files.sumOf { it.length() }
    if (size <= budget) return
    for (file in files.sortedBy { it.lastModified() }) {
        val length = file.length()
        if (file.delete()) size -= length
        if (size <= budget) break
    }
}

internal fun MediaEntry.thumbKey(): String =
    digest(MessageDigest.getInstance("SHA-256").digest((ratingKey() + ":thumb:640").toByteArray()))

class ThumbnailStore(private val dir: File, private val sessions: CameraSessionManager) {
    private val limit = Semaphore(3)
    private val locks = Array(32) { kotlinx.coroutines.sync.Mutex() }
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory()/8).coerceIn(1L,Int.MAX_VALUE.toLong()).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private fun orientation(bytes: ByteArray) = runCatching {
        val exif = androidx.exifinterface.media.ExifInterface(bytes.inputStream())
        exif.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,1).coerceIn(1,8)
    }.getOrDefault(1)

    suspend fun load(item: MediaEntry, online: Boolean): Bitmap? = withContext(Dispatchers.IO) {
        val prefix = item.thumbKey()
        locks[(prefix.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            limit.withPermit {
                try {
                    dir.mkdirs()
                    for (direction in 1..8) {
                        val id = "$prefix.$direction"
                        cache.get(id)?.let { return@withPermit it }
                        val path = File(dir,id)
                        if (!path.isFile) continue
                        val decoded = runCatching {
                            val bytes = path.readBytes()
                            if (orientation(bytes) == direction) Images.decode(bytes,640) else null
                        }.getOrNull()
                        if (decoded != null) {
                            path.setLastModified(System.currentTimeMillis())
                            cache.put(id,decoded)
                            return@withPermit decoded
                        }
                        path.delete()
                    }
                    if (!online) return@withPermit null
                    currentCoroutineContext().ensureActive()
                    val bytes = sessions.thumb(item.ref()) ?: return@withPermit null
                    currentCoroutineContext().ensureActive()
                    val image = Images.decode(bytes,640) ?: return@withPermit null
                    val id = "$prefix.${orientation(bytes)}"
                    cache.put(id,image)
                    runCatching {
                        val temp = File(dir,"$id.part")
                        try {
                            temp.writeBytes(bytes)
                            synchronized(dir) {
                                temp.renameTo(File(dir,id))
                                trimThumbnails(dir)
                            }
                        } finally { temp.delete() }
                    }
                    image
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
        }
    }
}
