package local.z30.assistant.ui.shoot

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.*
import local.z30.assistant.app.AppContainer
import local.z30.assistant.catalog.Kind
import local.z30.assistant.shoot.*
import local.z30.assistant.transfer.*

enum class Stage(val label: String) { Pick("选片"), Review("核对"), Run("合成"), Result("结果") }

class LocalModel(val app: AppContainer,val tool: Tool,val resolver: ContentResolver,
                 private val cache: File) : ViewModel() {
    val movie = tool == Tool.Movie
    var stage by mutableStateOf(Stage.Pick)
    var photos by mutableStateOf(listOf<Photo>())
    var index by mutableIntStateOf(0)
    var problems by mutableStateOf(listOf<String>())
    var busy by mutableStateOf(false)
    var folder by mutableStateOf(app.transfers.storage.folder.value)
    var choices by mutableStateOf(listOf<Size>())
    var size by mutableStateOf<Size?>(null)
    var codecs = emptyMap<Size,String>()
    var frame by mutableIntStateOf(0)
    var result by mutableStateOf("")
    var success by mutableStateOf(false)
    var publishing by mutableStateOf(false)
    private var job: Job? = null

    fun clear() {
        if (busy || stage == Stage.Run) return
        photos = emptyList()
        problems = emptyList()
        index = 0
        stage = Stage.Pick
    }
    suspend fun downloads(): List<Pair<String,String>> = withContext(Dispatchers.IO) {
        app.database.tasks().all().mapNotNull { t ->
            ensureActive()
            val uri = t.uri ?: return@mapNotNull null
            if (t.source.kind != Kind.JPEG || t.source.key.startsWith("local:") ||
                t.phase !in setOf(Phase.Done,Phase.Skipped) || t.outputHash == null) return@mapNotNull null
            if (runCatching { app.transfers.storage.hash(uri) }.getOrNull() != t.outputHash) null
            else uri to t.filename()
        }.distinctBy { it.first }
    }
    fun add(uris: List<Uri>) {
        if (busy || uris.isEmpty()) return
        busy = true
        viewModelScope.launch {
            try {
                val existing = photos
                val issues = mutableListOf<String>()
                photos = withContext(Dispatchers.IO) {
                    val hashes = existing.mapTo(mutableSetOf()) { it.hash }
                    val added = mutableListOf<Photo>()
                    for (uri in uris) {
                        ensureActive()
                        val name = resolver.filename(uri)
                        try {
                            val p = resolver.photo(uri,name)
                            resolver.preview(p,96).recycle()
                            if (hashes.add(p.hash)) added += p else issues += "$name · 重复照片"
                        } catch (_: SecurityException) { issues += "$name · 读取权限不可用" }
                        catch (_: Exception) { issues += "$name · 无法读取或不是 JPEG" }
                    }
                    (existing+added).sortedWith(photoOrder)
                }
                problems = issues
                index = 0
            } finally { busy = false }
        }
    }
    fun review() {
        if (busy || photos.size < 2) return
        busy = true
        stage = Stage.Review
        size = null
        choices = emptyList()
        viewModelScope.launch {
            try {
                if (movie) {
                    codecs = withContext(Dispatchers.IO) { runCatching { encoders() }.getOrDefault(emptyMap()) }
                    choices = codecs.keys.toList()
                    size = choices.firstOrNull()
                } else {
                    choices = availableSizes(photos.first())
                    size = choices.firstOrNull()?.takeIf { it == photos.first().display }
                }
            } finally { busy = false }
        }
    }
    fun remove() {
        photos = photos.filterIndexed { i,_ -> i != index }
        index = index.coerceAtMost(maxOf(0,photos.lastIndex))
        if (photos.size < 2) stage = Stage.Pick else if (stage == Stage.Review) review()
    }
    fun stop(reason: String) {
        if (stage == Stage.Run && !publishing) job?.cancel(CancellationException(reason))
    }
    fun start() {
        val target = size ?: return
        if (stage != Stage.Review || busy || folder.isBlank()) return
        val list = photos
        val location = folder
        val name = "Z30_${System.currentTimeMillis()}" + if (movie) "_timelapse.mp4" else "_trail.jpg"
        stage = Stage.Run
        frame = 0
        success = false
        publishing = false
        job = viewModelScope.launch {
            var saved = false
            try {
                withContext(Dispatchers.IO) {
                    check(app.transfers.storage.writable(location)) { "保存目录不可写，请重新选择" }
                    val estimate = if (movie) bitrate(target).toLong()*list.size/80
                        else target.width.toLong()*target.height*3
                    SpaceBudget.checkOutput(cache,estimate,location)
                    val temp = File.createTempFile("z30-render-", ".part",cache)
                    try {
                        val codec = if (movie) checkNotNull(codecs[target]) else null
                        resolver.render(list,target,codec,temp,{ frame = it }) {
                            ensureActive()
                            publishing = true
                            app.transfers.publishLocal(temp,name,location,target.width,target.height)
                            saved = true
                        }
                    } finally { temp.delete() }
                }
            } catch (e: CancellationException) {
                result = "${e.message} · 已保留选片，可重新开始"
                throw e
            } catch (_: SecurityException) { result = "文件或目录权限已失效，请重新选择" }
            catch (_: OutOfMemoryError) { result = "内存不足，请选择较小尺寸" }
            catch (e: Exception) {
                if (e.isStorageFull()) {
                    result = "存储空间不足，请释放空间并核对传输记录后再试"
                    app.transfers.pauseForSpace()
                } else result = "合成失败 · ${e.message ?: "请检查空间和编码器"}"
            }
            finally {
                if (saved) {
                    success = true
                    result = "$name\n$target\n" + if (location == DEFAULT_FOLDER)
                        (if (movie) "Movies/Z30" else "Pictures/Z30") else location
                }
                publishing = false
                stage = Stage.Result
            }
        }
    }
}
