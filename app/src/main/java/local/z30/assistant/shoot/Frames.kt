package local.z30.assistant.shoot

import kotlinx.coroutines.*

data class Size(val width: Int,val height: Int) {
    override fun toString() = "$width × $height"
}
data class Photo(val uri: String,val name: String,val size: Size,val orientation: Int,
                 val taken: String?,val hash: String) {
    val display get() = if (orientation in 5..8) Size(size.height,size.width) else size
}

val photoOrder = compareBy<Photo>({ it.taken == null },{ it.taken },{ it.name },{ it.uri })
val movieSizes = listOf(Size(1920,1080),Size(1280,720))
fun trailSizes(size: Size,remaining: Long): List<Size> {
    val budget = remaining/10*6
    return generateSequence(size) { if (it.width < 2 || it.height < 2) null else Size(it.width/2,it.height/2) }
        .takeWhile { it == size || maxOf(it.width,it.height) >= 320 }
        .filter {
            val pixels = it.width.toLong()*it.height
            pixels <= Int.MAX_VALUE && pixels*12 + maxOf(it.width,it.height)*256L*8 + 8_388_608 <= budget
        }.toList()
}

fun lighten(acc: IntArray,input: IntArray,n: Int) {
    for (i in 0 until n) {
        val a = acc[i]
        val b = input[i]
        acc[i] = -0x1000000 or maxOf(a and 0xff0000,b and 0xff0000) or
            maxOf(a and 0xff00,b and 0xff00) or maxOf(a and 255,b and 255)
    }
}

// A failed frame or incomplete encoder drain must never reach publication.
suspend fun sequenceOutput(count: Int,frame: suspend (Int,Long) -> Unit,
                           finish: () -> Unit,publish: suspend () -> Unit) {
    require(count >= 2)
    repeat(count) {
        currentCoroutineContext().ensureActive()
        frame(it,it*100_000_000L)
    }
    currentCoroutineContext().ensureActive()
    finish()
    currentCoroutineContext().ensureActive()
    publish()
}
