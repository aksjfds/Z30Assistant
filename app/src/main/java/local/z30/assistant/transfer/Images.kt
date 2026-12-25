package local.z30.assistant.transfer

import android.graphics.*
import androidx.exifinterface.media.ExifInterface
import java.io.*

object Images {
    fun orientation(code: Int): Pair<Int, Boolean> = when (code) {
        2 -> 0 to true
        3 -> 180 to false
        4 -> 180 to true
        5 -> 90 to true
        6 -> 90 to false
        7 -> 270 to true
        8 -> 270 to false
        else -> 0 to false
    }

    fun matrix(code: Int, scale: Float = 1f): Matrix {
        val (degrees, flip) = orientation(code)
        return Matrix().apply {
            postRotate(degrees.toFloat())
            postScale(if (flip) -scale else scale, scale)
        }
    }

    private fun decode(limit: Int, orientation: Int, read: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read(opts)
        val longest = maxOf(opts.outWidth, opts.outHeight)
        if (longest <= 0) return null
        opts.inSampleSize = 1
        while (longest / opts.inSampleSize >= limit * 2) opts.inSampleSize *= 2
        opts.inJustDecodeBounds = false
        val image = read(opts) ?: return null
        val scale = minOf(1f, limit.toFloat() / maxOf(image.width, image.height))
        val matrix = matrix(orientation, scale)
        return Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true)
    }

    fun decode(bytes: ByteArray, limit: Int, fallback: Int = 1): Bitmap? {
        val direction = runCatching { ExifInterface(bytes.inputStream())
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, fallback) }.getOrDefault(fallback)
        return decode(limit, direction) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
    }

    fun details(file: File): String {
        val exif = runCatching { ExifInterface(file) }.getOrNull()
        return listOf("拍摄" to ExifInterface.TAG_DATETIME_ORIGINAL, "光圈" to ExifInterface.TAG_F_NUMBER,
            "快门" to ExifInterface.TAG_EXPOSURE_TIME, "ISO" to ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            "焦距" to ExifInterface.TAG_FOCAL_LENGTH, "镜头" to ExifInterface.TAG_LENS_MODEL)
            .joinToString("  ") { (name, tag) -> "$name ${exif?.getAttribute(tag) ?: "—"}" }
    }

    fun compress(file: File): File {
        val output = File(file.path + ".small")
        try {
            val exif = runCatching { ExifInterface(file) }.getOrNull()
            val direction = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) ?: 1
            val bitmap = checkNotNull(decode(2048, direction) { BitmapFactory.decodeFile(file.path, it) })
            output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
            val safe = ExifInterface(output)
            safe.setAttribute(ExifInterface.TAG_ORIENTATION, "1")
            for (key in listOf(ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_EXPOSURE_TIME,
                ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)) {
                exif?.getAttribute(key)?.let { safe.setAttribute(key, it) }
            }
            safe.saveAttributes()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(output.path, bounds)
            check(bounds.outWidth == bitmap.width && bounds.outHeight == bitmap.height)
            bitmap.recycle()
            return output
        } catch (e: Exception) { output.delete(); throw e }
    }
}
