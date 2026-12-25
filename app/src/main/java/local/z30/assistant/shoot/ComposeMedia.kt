package local.z30.assistant.shoot

import android.content.ContentResolver
import android.graphics.*
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.time.LocalDateTime
import java.time.format.*
import kotlinx.coroutines.*
import local.z30.assistant.transfer.Images
import local.z30.assistant.transfer.sha

fun ContentResolver.filename(uri: Uri): String = runCatching {
    query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull() ?: uri.lastPathSegment ?: "未知文件"

fun ContentResolver.photo(uri: Uri,name: String): Photo {
    require(uri.scheme == "content")
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    checkNotNull(openInputStream(uri)).use { BitmapFactory.decodeStream(it,null,bounds) }
    require(bounds.outMimeType == "image/jpeg" && bounds.outWidth > 0 && bounds.outHeight > 0)
    val exif = checkNotNull(openInputStream(uri)).use { ExifInterface(it) }
    val direction = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,1).takeIf { it in 1..8 } ?: 1
    val taken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
        runCatching { LocalDateTime.parse(it,DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss")
            .withResolverStyle(ResolverStyle.STRICT)).toString() }.getOrNull()
    }
    return Photo(uri.toString(),name,Size(bounds.outWidth,bounds.outHeight),direction,taken,
        checkNotNull(openInputStream(uri)).sha())
}

private fun ContentResolver.read(p: Photo,edge: Int): Bitmap {
    val options = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inSampleSize = 1
        while (maxOf(p.size.width,p.size.height)/inSampleSize >= edge*2L) inSampleSize *= 2
    }
    return openInputStream(Uri.parse(p.uri))?.use { BitmapFactory.decodeStream(it,null,options) }
        ?: error("${p.name} 无法读取，请重新选片")
}

private fun Bitmap.draw(input: Bitmap,orientation: Int,y: Int = 0,fullHeight: Int = height) {
    val matrix = Images.matrix(orientation)
    val rect = RectF(0f,0f,input.width.toFloat(),input.height.toFloat())
    matrix.mapRect(rect)
    val scale = minOf(width/rect.width(),fullHeight/rect.height())
    matrix.postScale(scale,scale)
    matrix.postTranslate(width/2f-rect.centerX()*scale,fullHeight/2f-rect.centerY()*scale-y)
    val canvas = Canvas(this)
    canvas.drawColor(Color.BLACK)
    canvas.drawBitmap(input,matrix,Paint(Paint.FILTER_BITMAP_FLAG))
}

fun ContentResolver.preview(p: Photo,edge: Int): Bitmap {
    val input = read(p,edge)
    try {
        val scale = minOf(1f,edge.toFloat()/maxOf(p.display.width,p.display.height))
        return Bitmap.createBitmap(maxOf(1,(p.display.width*scale).toInt()),
            maxOf(1,(p.display.height*scale).toInt()),Bitmap.Config.ARGB_8888).apply { draw(input,p.orientation) }
    } finally { input.recycle() }
}

fun availableSizes(p: Photo): List<Size> = Runtime.getRuntime().run {
    trailSizes(p.display,maxMemory()-totalMemory()+freeMemory())
}

// Keep all EGL work on this IO thread. The first suspension is after finish().
suspend fun ContentResolver.render(photos: List<Photo>,size: Size,codec: String?,file: File,
                                   progress: (Int) -> Unit,publish: suspend () -> Unit) {
    val job = currentCoroutineContext().job
    val w = size.width
    val h = size.height
    val video = codec?.let { Avc(size,job) }
    if (video == null) check(size in availableSizes(photos.first())) { "内存不足，请重新选择较小尺寸" }
    val output = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    var strip: Bitmap? = null
    try {
        if (video != null) video.open(file,checkNotNull(codec))
        else strip = Bitmap.createBitmap(w,minOf(256,h),Bitmap.Config.ARGB_8888)
        val block = strip
        val acc = IntArray((block?.height ?: 0)*w)
        val pixels = IntArray(acc.size)
        sequenceOutput(photos.size,{ index,ns ->
            val p = photos[index]
            progress(index+1)
            val uri = Uri.parse(p.uri)
            check(openInputStream(uri)?.sha() == p.hash) { "${p.name} 已变化，请重新选片" }
            job.ensureActive()
            val input = read(p,maxOf(w,h))
            try {
                job.ensureActive()
                if (video != null) {
                    output.draw(input,p.orientation)
                    video.append(output,ns)
                } else {
                    checkNotNull(block)
                    for (y in 0 until h step 256) {
                        job.ensureActive()
                        val rows = minOf(256,h-y)
                        block.draw(input,p.orientation,y,h)
                        block.getPixels(pixels,0,w,0,0,w,rows)
                        output.getPixels(acc,0,w,0,y,w,rows)
                        lighten(acc,pixels,w*rows)
                        output.setPixels(acc,0,w,0,y,w,rows)
                    }
                }
            } finally { input.recycle() }
        },{
            if (video != null) video.finish()
            else file.outputStream().use { check(output.compress(Bitmap.CompressFormat.JPEG,95,it)) }
            check(file.length() > 0)
        },publish)
    } finally {
        output.recycle()
        strip?.recycle()
        video?.close()
    }
}
