package local.z30.assistant.transfer

import android.graphics.*
import androidx.exifinterface.media.ExifInterface
import java.io.Closeable
import java.io.File
import kotlin.math.*

data class Region(val bitmap: Bitmap, val left: Float, val top: Float, val right: Float, val bottom: Float)

@Suppress("DEPRECATION")
class RegionPreview(file: File, fallback: Int) : Closeable {
    private val direction = runCatching {
        ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, fallback)
    }.getOrDefault(fallback)
    private val decoder = checkNotNull(BitmapRegionDecoder.newInstance(file.path, false))
    private val transform = Images.matrix(direction)
    private val bounds = RectF(0f, 0f, decoder.width.toFloat(), decoder.height.toFloat()).also {
        transform.mapRect(it)
        transform.postTranslate(-it.left, -it.top)
    }
    private val inverse = Matrix().also { check(transform.invert(it)) }
    val width = bounds.width().roundToInt()
    val height = bounds.height().roundToInt()

    @Synchronized fun region(left: Float, top: Float, right: Float, bottom: Float): Region? {
        if (decoder.isRecycled) return null
        val area = RectF(left * width, top * height, right * width, bottom * height)
        inverse.mapRect(area)
        val rect = Rect()
        area.roundOut(rect)
        if (!rect.intersect(0, 0, decoder.width, decoder.height)) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (max(rect.width(), rect.height()) / inSampleSize > 2560) inSampleSize *= 2
        }
        val raw = decoder.decodeRegion(rect, options) ?: return null
        val bitmap = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Images.matrix(direction), true)
        area.set(rect)
        transform.mapRect(area)
        return Region(bitmap, area.left / width, area.top / height, area.right / width, area.bottom / height)
    }
    @Synchronized override fun close() { if (!decoder.isRecycled) decoder.recycle() }
}

class PreviewFiles(private val dir: File) : Closeable {
    private val owned = mutableListOf<File>()
    private var decoder: RegionPreview? = null
    fun newFile(): File = File.createTempFile("z30-preview-", ".tmp", dir).also { owned.add(it) }
    fun open(input: File, nef: Boolean, active: () -> Unit): RegionPreview? {
        val fallback = runCatching { ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }
            .getOrDefault(1)
        val source = if (nef) {
            val best = JpegRanges.largest(input, active) ?: return null
            newFile().also { best.copy(input, it, active) }
        } else input
        active()
        return RegionPreview(source, fallback).also { decoder = it }
    }
    override fun close() {
        try { decoder?.close() } finally { owned.forEach { it.delete() }; owned.clear() }
    }
}
