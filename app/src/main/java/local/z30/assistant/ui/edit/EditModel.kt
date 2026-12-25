package local.z30.assistant.ui.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import local.z30.assistant.app.AppContainer
import local.z30.assistant.edit.*
import local.z30.assistant.shoot.filename
import local.z30.assistant.transfer.*

data class Pick(val uri: Uri,val name: String? = null,val expected: String? = null,val temporary: Boolean = false)
fun TransferTask.pick() = Pick(Uri.parse(checkNotNull(uri)),filename(),outputHash)

class EditModel(val app: AppContainer,context: Context) : ViewModel() {
    val resolver = context.contentResolver
    private val media = Media(resolver,context.cacheDir)
    val styles = Styles(context)
    private val exports = ExportQueue(context,app.transfers,media,styles)
    private val lock = Mutex()
    var selected by mutableStateOf(listOf<Source>())
    var sample by mutableStateOf<Source?>(null)
    var errors by mutableStateOf(listOf<String>())
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var base by mutableStateOf<Bitmap?>(null)
    private var history = History()
    var recipe by mutableStateOf(EditRecipe())
    var draft by mutableStateOf<EditRecipe?>(null)
    var saved by mutableStateOf(EditRecipe())
    var tab by mutableIntStateOf(0)
    var original by mutableStateOf(false)
    var importing by mutableStateOf(false)
    var styleKeys by mutableStateOf(styles.names("lut:"))
    var presets by mutableStateOf(styles.names("p:"))
    var folder by mutableStateOf(app.transfers.storage.folder.value)
    var sync by mutableStateOf(false)
    var extract by mutableStateOf(false)
    var factor by mutableIntStateOf(1)
    var pending by mutableStateOf<Batch?>(null)
    var result by mutableStateOf<Batch?>(null)
    var running by mutableStateOf(false)
    var current by mutableStateOf<Item?>(null)
    var ready by mutableStateOf(false)
    private var job: Job? = null
    private var cancelRest = false

    init {
        viewModelScope.launch {
            try { pending = withContext(Dispatchers.IO) { exports.load()?.takeUnless { it.complete } } }
            catch (_: Exception) { message = "无法读取上次导出记录" }
            finally { ready = true }
        }
    }
    fun clear() {
        base = null
        selected = emptyList()
        errors = emptyList()
        sample = null
        history = History()
        recipe = history.current
        draft = null
        saved = recipe
        tab = 0
        original = false
        message = ""
    }
    fun commit(next: EditRecipe) {
        history.apply(next)
        recipe = history.current
        draft = null
        original = false
    }
    fun undo() { history.undo(); recipe = history.current; draft = null }
    val unsaved get() = recipe != saved || draft != null
    val canUndo get() = history.canUndo

    fun select(entries: List<Pick>,append: Boolean = false,auto: (() -> Unit)? = null) {
        if (busy || entries.isEmpty()) return
        busy = true
        message = ""
        viewModelScope.launch {
            val failures = mutableListOf<String>()
            val accepted = if (append) selected.toMutableList() else mutableListOf()
            try {
                withContext(Dispatchers.IO) {
                    for (pick in entries) {
                        ensureActive()
                        val name = pick.name ?: resolver.filename(pick.uri)
                        try {
                            val s = media.read(pick.uri,name,pick.temporary,pick.expected,{ ensureActive() }) { s,_ -> s }
                            if (accepted.any { it.hash == s.hash }) failures.add("$name · 重复照片")
                            else accepted.add(s)
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failures.add("$name · 文件无法打开，${e.message.orEmpty()}") }
                    }
                }
                errors = failures
                if (accepted.isNotEmpty()) {
                    selected = accepted.toList()
                    if (!append) sample = selected.first()
                }
            } finally { busy = false }
            if (!append && failures.isEmpty() && accepted.size == 1 && !accepted.first().nef && auto != null)
                open(auto)
        }
    }

    suspend fun thumb(s: Source): Bitmap {
        return withContext(Dispatchers.IO) {
            media.read(Uri.parse(s.uri),s.name,s.temporary,s.hash,{ ensureActive() }) { _,f ->
                media.preview(f,s,200)
            }
        }
    }
    fun open(done: () -> Unit) {
        val s = sample ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                base = withContext(Dispatchers.IO) {
                    media.read(Uri.parse(s.uri),s.name,s.temporary,s.hash,{ ensureActive() }) { _,f -> media.preview(f,s) }
                }
                done()
            } catch (e: Exception) { message = e.message ?: "请重新选择照片" }
            finally { busy = false }
        }
    }

    suspend fun preview(bmp: Bitmap,r: EditRecipe): Pair<Bitmap,Bitmap> = withContext(Dispatchers.Default) {
        lock.withLock {
            val rot = r.geometry.turns
            val turned = if (rot == 0) bmp else Bitmap.createBitmap(bmp,0,0,bmp.width,bmp.height,
                Matrix().apply { postRotate(rot*90f) },true)
            val bounds = r.geometry.crop.bounds(Dimensions(turned.width,turned.height))
            val original = Bitmap.createBitmap(turned,bounds.left,bounds.top,bounds.size.w,bounds.size.h)
            val w = original.width
            val h = original.height
            val data = IntArray(w*h)
            original.getPixels(data,0,w,0,0,w,h)
            val output = GpuPass.preview(data,w,h,r,styles.resolve(r.style))
            ensureActive()
            original to Bitmap.createBitmap(output,w,h,Bitmap.Config.ARGB_8888)
        }
    }

    fun cube(uri: Uri) {
        if (importing) return
        importing = true
        message = ""
        val session = history
        viewModelScope.launch {
            try {
                val key = withContext(Dispatchers.IO) {
                    checkNotNull(resolver.openInputStream(uri)).use { styles.addCube(resolver.filename(uri),it) }
                }
                styleKeys = styles.names("lut:")
                if (history === session && !running && base != null) commit(recipe.copy(style = key,strength = 100))
            } catch (e: Exception) { message = e.message ?: "无法读取 LUT" }
            finally { importing = false }
        }
    }
    fun tryStyle(key: String,preview: EditRecipe? = null) {
        val session = history
        val start = recipe
        val tool = tab
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { styles.resolve(key) }
                if (session !== history || recipe != start || tool != tab || running || base == null) return@launch
                if (preview != null) draft = preview.copy(geometry = recipe.geometry)
                else commit(recipe.copy(style = key,strength = 100))
            } catch (e: Exception) { message = e.message.orEmpty() }
        }
    }
    fun prepare(raw: Boolean) {
        extract = raw
        sync = false
        factor = 1
        result = null
        message = ""
        folder = app.transfers.storage.folder.value
    }
    fun freeze() = Batch(selected.map { Item(it) },recipe,checkNotNull(sample).hash,sync,extract,folder,factor)
    fun pause(cancel: Boolean = false) {
        if (!running) return
        cancelRest = cancelRest || cancel
        job?.cancel()
    }
    fun run(batch: Batch) {
        if (running || busy || !ready) return
        message = ""
        current = null
        result = batch
        pending = batch
        running = true
        cancelRest = false
        job = viewModelScope.launch {
            try {
                val end = withContext(Dispatchers.IO) {
                    lock.withLock {
                        exports.execute(batch,{ result = it; pending = it.takeUnless { b -> b.complete } },{ current = it })
                    }
                }
                if (end.complete && !end.extract && sample?.hash == end.sample) saved = end.recipe
            } catch (e: CancellationException) {
                val last = result ?: batch
                val next = withContext(NonCancellable+Dispatchers.IO) {
                    runCatching { exports.checkpoint(last,cancelRest) }.getOrElse {
                        message = "无法保存暂停状态，请核对传输记录"
                        last
                    }
                }
                result = next
                pending = next.takeUnless { it.complete }
                throw e
            } catch (e: Exception) {
                if (e.isStorageFull()) {
                    message = "存储空间不足，请释放空间后继续导出"
                    app.transfers.pauseForSpace()
                } else message = e.message ?: "导出中断"
            }
            finally { current = null; running = false }
        }
    }
    fun relink(picks: List<Pick>) {
        val batch = result ?: return
        if (busy || running || picks.isEmpty()) return
        busy = true
        viewModelScope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    val refs = picks.associateBy { pick ->
                        ensureActive()
                        checkNotNull(resolver.openInputStream(pick.uri)).sha()
                    }
                    var count = 0
                    val updated = batch.copy(items = batch.items.map { row ->
                        val fresh = refs[row.source.hash]
                        if (fresh == null || row.status !in setOf(Outcome.Failed,Outcome.Waiting,Outcome.Cancelled)) row
                        else {
                            count++
                            row.copy(source = row.source.copy(uri = fresh.uri.toString(),temporary = fresh.temporary))
                        }
                    })
                    check(count > 0) { "与待处理原件的摘要不匹配，未更换任何文件" }
                    exports.save(updated)
                    updated
                }
                result = next
                pending = next
                message = "已核对并更新匹配的原件，请手动继续"
            } catch (e: Exception) { message = e.message ?: "无法核对原件" }
            finally { busy = false }
        }
    }

    fun forget() {
        if (!running && !busy) { exports.forget(); pending = null; result = null }
    }
}
