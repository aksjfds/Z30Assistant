package local.z30.assistant.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import java.io.ByteArrayOutputStream

object CameraFactory {
    fun create(@Suppress("UNUSED_PARAMETER") context: Context): CameraPort = createPort(::sample)
    internal fun createPort(jpeg: (Int) -> ByteArray) = FakeCameraPort(jpeg = jpeg)

    private fun sample(index: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(640, 424, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(0xff182438.toInt())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = 0xffffd451.toInt()
            canvas.drawCircle(90f + index % 460, 135f, 52f, paint)
            paint.color = 0xff38635e.toInt()
            canvas.drawCircle(340f, 670f, 460f, paint)
            paint.color = -1
            paint.textSize = 36f
            canvas.drawText("Z30  /  SAMPLE  $index", 32f, 378f, paint)
            ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it))
                it.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}
