package local.z30.assistant.edit

import android.content.ContentResolver
import android.graphics.*
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlinx.serialization.Serializable
import local.z30.assistant.transfer.*
import kotlin.math.*

@Serializable data class Source(val uri: String,val name: String,val hash: String,val size: Dimensions,
                                val direction: Int,val nef: Boolean,val temporary: Boolean) {
    val small get() = nef && min(size.w,size.h) < 1024
    fun output(extract: Boolean) = name.substringBeforeLast('.')+if (extract) "_preview.jpg" else "_edit.jpg"
}

private fun dimensions(f: File): Dimensions? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path,o)
    if (o.outMimeType != "image/jpeg" || o.outWidth <= 0 || o.outHeight <= 0) return null
    val size = Dimensions(o.outWidth,o.outHeight)
    o.inSampleSize = 1
    o.inJustDecodeBounds = false
    while (max(size.w,size.h)/o.inSampleSize.coerceAtLeast(1) > 256)
        o.inSampleSize = o.inSampleSize.coerceAtLeast(1)*2
    val probe = BitmapFactory.decodeFile(f.path,o) ?: return null
    probe.recycle()
    return size
}

fun extractNef(input: File,out: File,active: () -> Unit) {
    var area = 0L
    val work = File.createTempFile("candidate",".jpg",out.parentFile)
    fun consider() {
        val size = dimensions(work) ?: return
        if (size.w.toLong()*size.h > area) {
            area = size.w.toLong()*size.h
            work.copyTo(out,overwrite = true)
        }
    }
    try {
        runCatching { ExifInterface(input).thumbnailBytes }.getOrNull()?.let { work.writeBytes(it); consider() }
        for (range in NefPreviewReader.candidates(input)) {
            active()
            range.copy(input,work,active)
            consider()
        }
        check(area > 0) { "没有可读取的内嵌 JPEG，请保留 NEF 原片" }
    } finally { work.delete() }
}

// Document providers can return pipes. Copy once before EXIF and TIFF random access.
internal fun stageReadOnly(stream: java.io.InputStream,file: File,active: () -> Unit) {
    file.outputStream().use { out ->
        val buf = ByteArray(65536)
        while (true) {
            active()
            val n = stream.read(buf)
            if (n < 0) break
            check(n > 0) { "读取原件没有进展" }
            out.write(buf,0,n)
        }
    }
}

class Media(private val resolver: ContentResolver,private val dir: File) {
    fun <T> read(uri: Uri,name: String,temporary: Boolean,expected: String?,active: () -> Unit,
                 block: (Source,File) -> T): T {
        require(uri.scheme == "content")
        val input = File.createTempFile("source-",".tmp",dir)
        val jpeg = File(input.path+".jpg")
        try {
            checkNotNull(resolver.openInputStream(uri)) { "文件无法打开，请重新选择" }.use { stream ->
                stageReadOnly(stream,input,active)
            }
            val hash = input.inputStream().sha()
            check(expected == null || expected == hash) { "内容已改变，请重新选择原文件" }
            val nef = name.endsWith(".nef",true)
            if (nef) extractNef(input,jpeg,active)
            val file = if (nef) jpeg else input
            val size = dimensions(file) ?: error("仅支持 JPEG 和含有效预览的 NEF")
            fun orientation(f: File) = runCatching {
                ExifInterface(f).getAttributeInt(ExifInterface.TAG_ORIENTATION,0).takeIf { it in 1..8 }
            }.getOrNull()
            val code = orientation(file) ?: (if (nef) orientation(input) else null) ?: 1
            val source = Source(uri.toString(),name,hash,size.swap(if (code >= 5) 1 else 0),code,nef,temporary)
            return block(source,file)
        } finally { jpeg.delete(); input.delete() }
    }

    fun preview(file: File,s: Source,limit: Int = 1600): Bitmap {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (max(s.size.w,s.size.h)/inSampleSize >= 2*limit) inSampleSize *= 2
        }
        val bmp = checkNotNull(BitmapFactory.decodeFile(file.path,opts))
        val scale = min(1f,limit.toFloat()/max(bmp.width,bmp.height))
        return Bitmap.createBitmap(bmp,0,0,bmp.width,bmp.height,Images.matrix(s.direction,scale),true)
            .also { if (it !== bmp) bmp.recycle() }
    }
}

fun feasible(size: Dimensions,remaining: Long): List<Int> = generateSequence(1) { it*2 }
    .takeWhile { it == 1 || max(size.w,size.h)/it >= 256 }
    .filter {
        val d = size.scaled(it)
        val pixels = d.w.toLong()*d.h
        pixels <= Int.MAX_VALUE && pixels*6+12L*1024*1024 <= remaining/10*6
    }.toList()

fun remaining() = Runtime.getRuntime().run { maxMemory()-totalMemory()+freeMemory() }

@Suppress("DEPRECATION")
class InsufficientMemory : IllegalStateException("剩余内存不足，请改选较小尺寸")

fun encode(input: File,s: Source,r: EditRecipe,cube: CubeReader?,factor: Int,out: File,active: () -> Unit) {
    val bounds = r.geometry.bounds(s.size)
    if (factor !in feasible(bounds.size,remaining())) throw InsufficientMemory()
    val d = bounds.size.scaled(factor)
    val result = Bitmap.createBitmap(d.w,d.h,Bitmap.Config.ARGB_8888)
    try {
        val decoder = checkNotNull(BitmapRegionDecoder.newInstance(input.path,false))
        try {
            val transform = Images.matrix(s.direction).apply { postRotate(90f*r.geometry.turns) }
            val rect = RectF(0f,0f,decoder.width.toFloat(),decoder.height.toFloat())
            transform.mapRect(rect)
            transform.postTranslate(-rect.left-bounds.left,-rect.top-bounds.top)
            transform.postScale(d.w.toFloat()/bounds.size.w,d.h.toFloat()/bounds.size.h)
            val canvas = Canvas(result)
            canvas.concat(transform)
            val opts = BitmapFactory.Options().apply { inSampleSize = factor }
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val step = 512*factor
            for (y in 0 until decoder.height step step) for (x in 0 until decoder.width step step) {
                active()
                val tile = Rect(x,y,min(x+step,decoder.width),min(y+step,decoder.height))
                if (canvas.quickReject(RectF(tile),Canvas.EdgeType.BW)) continue
                val bitmap = checkNotNull(decoder.decodeRegion(tile,opts))
                try { canvas.drawBitmap(bitmap,null,tile,paint) } finally { bitmap.recycle() }
            }
        } finally { decoder.recycle() }
        val cpu = CpuPipeline(r,cube)
        val rows = max(1,262144/d.w)
        val buf = IntArray(d.w*min(rows,d.h))
        for (y in 0 until d.h step rows) {
            active()
            val count = min(rows,d.h-y)
            result.getPixels(buf,0,d.w,0,y,d.w,count)
            cpu.process(buf,count*d.w,active = active)
            result.setPixels(buf,0,d.w,0,y,d.w,count)
        }
        out.outputStream().use { check(result.compress(Bitmap.CompressFormat.JPEG,95,it)) }
    } finally { result.recycle() }
    val from = runCatching { ExifInterface(input) }.getOrNull()
    ExifInterface(out).apply {
        setAttribute(ExifInterface.TAG_ORIENTATION,"1")
        setAttribute(ExifInterface.TAG_IMAGE_WIDTH,d.w.toString())
        setAttribute(ExifInterface.TAG_IMAGE_LENGTH,d.h.toString())
        for (tag in listOf("DateTimeOriginal","Make","Model","LensModel","ExposureTime","FNumber",
            "PhotographicSensitivity","FocalLength","ExposureBiasValue"))
            from?.getAttribute(tag)?.let { setAttribute(tag,it) }
        saveAttributes()
    }
}
