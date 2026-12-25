package local.z30.assistant.transfer

import android.content.*
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import java.io.*
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import local.z30.assistant.camera.digest
import local.z30.assistant.catalog.Kind

const val DEFAULT_FOLDER = "系统相册 · Z30"
interface TransferStorage {
    val folder: MutableStateFlow<String>
    val temporary: MutableStateFlow<Boolean>
    fun reset()
    fun choose(uri: Uri, flags: Int, asDefault: Boolean): Boolean
    fun writable(location: String): Boolean
    fun staging(t: TransferTask): File
    fun hash(uri: String): String
    fun publication(t: TransferTask, file: File?): PublicationTarget
}

class Storage(private val context: Context) : TransferStorage {
    override fun publication(t: TransferTask, file: File?) = object : PublicationTarget {
        private val target = this@Storage.target(t)
        override fun create() = target.create().toString()
        override fun write(uri: String) = this@Storage.write(uri, checkNotNull(file))
        override fun hash(uri: String) = this@Storage.hash(uri)
        override fun finish(uri: String) = target.finish(Uri.parse(uri))
    }
    private val prefs = context.getSharedPreferences("destination", Context.MODE_PRIVATE)
    private val default = if (Build.VERSION.SDK_INT >= 29) DEFAULT_FOLDER else ""
    override val folder = MutableStateFlow(prefs.getString("location", default).orEmpty())
    override val temporary = MutableStateFlow(false)
    override fun reset() {
        folder.value = default
        temporary.value = false
        prefs.edit().remove("location").apply()
    }
    override fun choose(uri: Uri, flags: Int, asDefault: Boolean): Boolean {
        val tree = DocumentFile.fromTreeUri(context, uri) ?: return false
        if (!tree.isDirectory || !tree.canRead() || !tree.canWrite()) return false
        // Probe only a fresh, randomly named document. Never write into an existing child.
        val nonce = "Z30-" + java.util.UUID.randomUUID()
        val before = tree.listFiles().map { it.uri }.toSet()
        val probe = tree.createFile("application/octet-stream", nonce) ?: return false
        if (probe.uri in before || probe.name?.startsWith(nonce) != true) return false
        try {
            val bytes = nonce.toByteArray()
            context.contentResolver.openOutputStream(probe.uri, "w")?.use { it.write(bytes) } ?: return false
            if (hash(probe.uri.toString()) != bytes.inputStream().sha()) return false
        } finally { probe.delete() }
        val access = flags and (Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val transient = flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION == 0 || runCatching {
            context.contentResolver.takePersistableUriPermission(uri, access)
            context.contentResolver.persistedUriPermissions.none { it.uri == uri && it.isWritePermission && it.isReadPermission }
        }.getOrDefault(true)
        if (asDefault) {
            temporary.value = transient
            folder.value = uri.toString()
            if (!transient) prefs.edit().putString("location", uri.toString()).apply()
        }
        return true
    }
    override fun writable(location: String): Boolean {
        if (location == DEFAULT_FOLDER) return Build.VERSION.SDK_INT >= 29
        return runCatching {
            val dir = DocumentFile.fromTreeUri(context, Uri.parse(location))
            dir != null && dir.isDirectory && dir.canWrite() && dir.canRead()
        }.getOrDefault(false)
    }
    fun target(task: TransferTask): PublicTarget {
        val name = task.filename().replace(Regex("[/\\\\\\p{Cntrl}]"), "_").trimStart('.')
        require(name.isNotBlank())
        val mime = when (task.source.kind) {
            Kind.JPEG -> "image/jpeg"
            Kind.NEF -> "image/x-nikon-nef"
            Kind.VIDEO -> if (name.endsWith(".mov", true)) "video/quicktime"
                else if (name.endsWith(".avi", true)) "video/x-msvideo" else "video/mp4"
        }
        return if (task.destination == DEFAULT_FOLDER && Build.VERSION.SDK_INT >= 29)
            MediaStoreTarget(context.contentResolver, task, name, mime)
        else SafTarget(context, Uri.parse(task.destination), name, mime)
    }
    override fun staging(t: TransferTask) = File(context.filesDir, "transfers").apply { mkdirs() }
        .resolve("${t.taskId}-${t.attempt}.part")
    override fun hash(uri: String): String = checkNotNull(context.contentResolver.openInputStream(Uri.parse(uri))).sha()
    fun write(uri: String, file: File) {
        checkNotNull(context.contentResolver.openOutputStream(Uri.parse(uri), "w")).use { out ->
            file.inputStream().use { input -> input.copyTo(out, 65536) }
        }
    }
}

fun InputStream.sha(): String = use { input ->
    val hash = MessageDigest.getInstance("SHA-256")
    val block = ByteArray(65536)
    while (true) {
        val n = input.read(block)
        if (n < 0) break
        hash.update(block, 0, n)
    }
    digest(hash.digest())
}

class StageTarget(private val file: File, private val checkActive: () -> Unit) : DescriptorTarget() {
    override fun openDescriptor(): ParcelFileDescriptor = ParcelFileDescriptor.open(file,
        ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE)
    override fun openStream(): DataSink = object : DataSink {
        val stream = file.outputStream()
        override fun write(bytes: ByteArray, offset: Int, count: Int) {
            checkActive()
            stream.write(bytes, offset, count)
        }
        override fun close() = stream.close()
    }
}

interface PublicTarget {
    fun create(): Uri
    fun finish(uri: Uri)
}

@androidx.annotation.RequiresApi(29)
class MediaStoreTarget(private val resolver: ContentResolver, private val task: TransferTask,
                       private val name: String, private val mime: String) : PublicTarget {
    override fun create(): Uri {
        val video = task.source.kind == Kind.VIDEO
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return checkNotNull(resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, task.tempName + "." + name.substringAfterLast('.'))
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/Z30/" else "Pictures/Z30/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
    }
    override fun finish(uri: Uri) {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.DISPLAY_NAME),
            null, null, null).use { cursor ->
            check(cursor != null && cursor.moveToFirst())
            if (cursor.getInt(0) == 0) return
            check(cursor.getString(1).startsWith(task.tempName + "."))
        }
        val chosen = if (task.source.key.startsWith("local:")) {
            val video = task.source.kind == Kind.VIDEO
            val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val existing = mutableSetOf<String>()
            resolver.query(collection,arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                MediaStore.MediaColumns.RELATIVE_PATH+" = ?",arrayOf(if (video) "Movies/Z30/" else "Pictures/Z30/"),null)?.use {
                while (it.moveToNext()) existing.add(it.getString(0))
            }
            separateName(name,existing)
        } else name
        check(resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, chosen)
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null) == 1)
    }
}

fun separateName(name: String,existing: Set<String>): String = generateSequence(1) { it+1 }.map { n ->
    if (n == 1) name else name.substringBeforeLast('.') + "_$n." + name.substringAfterLast('.')
}.first { it !in existing }

class SafTarget(private val context: Context, private val tree: Uri,
                private val name: String, private val mime: String) : PublicTarget {
    override fun create(): Uri {
        val folder = DocumentFile.fromTreeUri(context, tree) ?: throw SecurityException()
        if (!folder.canRead() || !folder.canWrite()) throw SecurityException()
        val existing = folder.listFiles()
        val names = existing.mapNotNull { it.name }.toSet()
        val chosen = separateName(name,names)
        val created = checkNotNull(folder.createFile(mime, chosen))
        check(existing.none { it.uri == created.uri } && created.length() == 0L)
        return created.uri
    }
    override fun finish(uri: Uri) = Unit
}
