package local.z30.assistant.edit

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import local.z30.assistant.shoot.filename
import local.z30.assistant.transfer.*

@Serializable enum class Outcome { Waiting, Done, Failed, Cancelled, Review }

@Serializable data class Item(
    val source: Source,val id: String = UUID.randomUUID().toString(),
    val status: Outcome = Outcome.Waiting,val reason: String = "",val uri: String? = null,
    val actual: String? = null,val scaleOverride: Int? = null,val memoryFailure: Boolean = false
)

@Serializable data class Batch(
    val items: List<Item>,val recipe: EditRecipe,val sample: String,val sync: Boolean,
    val extract: Boolean,val folder: String,val factor: Int,
    val retryIds: Set<String>? = null
) {
    val complete get() = items.isNotEmpty() && items.all { it.status == Outcome.Done }
    fun settings(s: Source) = recipe.forItem(sample == s.hash,sync)
    fun retry(status: Outcome) = copy(retryIds = items.filter { it.status == status }.map { it.id }.toSet(),items = items.map {
        if (it.status == status && status in setOf(Outcome.Failed,Outcome.Cancelled,Outcome.Review))
            it.copy(status = Outcome.Waiting,reason = "") else it
    })
    fun resizable() = items.filter { !extract && it.status == Outcome.Failed && it.memoryFailure }
    fun smaller(memory: Long): List<Int> = resizable().map { item ->
        val s = item.source
        feasible(settings(s).geometry.bounds(s.size).size,memory).filter { it > (item.scaleOverride ?: factor) }
    }.reduceOrNull { a,b -> a.intersect(b.toSet()).toList() }.orEmpty()

    fun resizeFailed(scale: Int): Batch {
        val failed = resizable()
        require(failed.isNotEmpty() && scale > 0 && scale.countOneBits() == 1 &&
            failed.all { scale > (it.scaleOverride ?: factor) })
        return copy(retryIds = failed.map { it.id }.toSet(),items = items.map {
            if (it in failed) it.copy(status = Outcome.Waiting,reason = "",scaleOverride = scale,memoryFailure = false)
            else it
        })
    }
    fun cancel() = copy(items = items.map {
        if (it.status == Outcome.Waiting) it.copy(status = Outcome.Cancelled) else it
    })
}

suspend fun runBatch(initial: Batch,save: (Batch) -> Unit,
                     onFull: suspend () -> Unit = {},process: suspend (Item) -> Item): Batch {
    var batch = initial
    save(batch)
    for ((i,item) in initial.items.withIndex()) {
        currentCoroutineContext().ensureActive()
        if (item.status != Outcome.Waiting || initial.retryIds?.contains(item.id) == false) continue
        val next = try { process(item) }
        catch (e: CancellationException) { throw e }
        catch (_: OutOfMemoryError) { item.copy(status = Outcome.Failed,reason = "内存不足，请选择小尺寸",memoryFailure = true) }
        catch (e: Exception) {
            if (e.isStorageFull()) {
                onFull()
                val stopped = item.copy(reason = "存储空间不足，请释放空间后继续，已有保存记录将先核对")
                return batch.copy(items = batch.items.toMutableList().apply { set(i,stopped) }).also(save)
            }
            item.copy(status = Outcome.Failed,memoryFailure = e is InsufficientMemory,reason = e.message ?: "无法处理，请重新选择文件或目录")
        }
        batch = batch.copy(items = batch.items.toMutableList().apply { set(i,next) })
        save(batch)
    }
    if (batch.retryIds != null) {
        batch = batch.copy(retryIds = null)
        save(batch)
    }
    return batch
}

class ExportQueue(private val context: Context,private val queue: QueueRunner,
                  private val media: Media,private val styles: Styles) {
    private val journal = AtomicFile(File(context.filesDir,"photo-export.json"))
    fun load(): Batch? = if (journal.baseFile.exists() || File(journal.baseFile.path+".bak").exists()) Json.decodeFromString<Batch>(journal.readFully().decodeToString()) else null
    fun forget() = journal.delete()
    fun save(batch: Batch) {
        val output = journal.startWrite()
        try {
            output.write(Json.encodeToString(batch).encodeToByteArray())
            journal.finishWrite(output)
        } catch (e: Exception) { journal.failWrite(output); throw e }
    }
    suspend fun checkpoint(batch: Batch,cancel: Boolean): Batch {
        val reconciled = batch.copy(items = batch.items.map { item ->
            if (item.status != Outcome.Waiting) return@map item
            val record = queue.exportRecord(item.id) ?: return@map item
            val uri = record.uri
            if (record.phase == Phase.Done && uri != null && uri != item.source.uri)
                item.copy(status = Outcome.Done,uri = uri,actual = context.contentResolver.filename(Uri.parse(uri)))
            else item.copy(status = Outcome.Review,reason = "请核对保存结果",uri = uri)
        })
        return (if (cancel) reconciled.cancel() else reconciled).also(::save)
    }
    suspend fun execute(batch: Batch,update: (Batch) -> Unit,start: (Item) -> Unit): Batch {
        val protected = batch.items.mapTo(mutableSetOf()) { it.source.uri }
        val cube by lazy { styles.resolve(batch.recipe.style) }
        return runBatch(batch,{ save(it); update(it) },queue::pauseForSpace) { item ->
            start(item)
            val s = item.source
            val r = batch.settings(s)
            val factor = item.scaleOverride ?: batch.factor
            val name = s.output(batch.extract)
            val job = currentCoroutineContext().job
            // A crash can occur after the Room commit but before advancing the JSON batch.
            if (queue.localRecord(item.id) == null) {
                check(queue.storage.writable(batch.folder)) { "保存目录失效，请重新授权" }
                val temp = File.createTempFile("edit-",".jpg",context.cacheDir)
                try {
                    media.read(Uri.parse(s.uri),s.name,s.temporary,s.hash,{ job.ensureActive() }) { _,file ->
                        val outputSize = r.geometry.bounds(s.size).size.scaled(factor)
                        val estimate = if (batch.extract) file.length() else outputSize.w.toLong()*outputSize.h*3
                        SpaceBudget.checkOutput(context.cacheDir,estimate,batch.folder)
                        if (batch.extract) {
                            check(s.nef)
                            file.copyTo(temp,overwrite = true)
                        } else encode(file,s,r,cube,factor,temp) { job.ensureActive() }
                    }
                    job.ensureActive()
                    val dims = if (batch.extract) s.size else r.geometry.bounds(s.size).size.scaled(factor)
                    try {
                        queue.publishLocal(temp,name,batch.folder,dims.w,dims.h,item.id,
                            if (batch.extract) "提取预览" else "调色副本 · JPEG 95",protected)
                    } catch (e: Exception) {
                        if (e is CancellationException || e.isStorageFull() || queue.localRecord(item.id) == null) throw e
                    }
                } finally { temp.delete() }
            }
            val record = checkNotNull(queue.localRecord(item.id))
            if (record.phase == Phase.NeedsReview) queue.reconcile(record)
            val final = checkNotNull(queue.exportRecord(item.id))
            val uri = final.uri
            if (final.phase == Phase.Done && uri != null && uri != s.uri)
                item.copy(status = Outcome.Done,uri = uri,actual = context.contentResolver.filename(Uri.parse(uri)))
            else item.copy(status = Outcome.Review,reason = "保存结果待核对，请查看传输记录",uri = uri)
        }
    }
}
