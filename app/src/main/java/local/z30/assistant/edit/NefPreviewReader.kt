package local.z30.assistant.edit

import java.io.File
import java.io.RandomAccessFile
import local.z30.assistant.transfer.JpegRange

object NefPreviewReader {
    fun candidates(source: File): List<JpegRange> = RandomAccessFile(source,"r").use { f ->
        val end = f.length()
        fun valid(at: Long,n: Long) = at >= 0 && n >= 0 && at <= end-n
        if (end < 8) return emptyList()
        val little = when (f.readUnsignedShort()) { 0x4949 -> true; 0x4d4d -> false; else -> return emptyList() }
        fun word(at: Long): Int {
            f.seek(at)
            val n = f.readUnsignedShort()
            return if (little) (n shr 8) or ((n and 255) shl 8) else n
        }
        fun long(at: Long): Long {
            f.seek(at)
            val n = f.readInt()
            return (if (little) Integer.reverseBytes(n) else n).toLong() and 0xffffffffL
        }
        if (word(2) != 42) return emptyList()
        val queue = ArrayDeque<Long>()
        val seen = mutableSetOf<Long>()
        val result = mutableListOf<JpegRange>()
        fun enqueue(at: Long) {
            if (at >= 8 && queue.size < 64 && valid(at,2) && at !in seen) queue.addLast(at)
        }
        enqueue(long(4))
        while (queue.isNotEmpty() && seen.size < 64) {
            val at = queue.removeFirst()
            if (!seen.add(at)) continue
            val count = word(at)
            if (count > 4096 || !valid(at+2,count*12L+4)) continue
            val tags = mutableMapOf<Int,Long>()
            repeat(count) { i ->
                val entry = at+2+12L*i
                val tag = word(entry)
                if (tag !in listOf(0x14a,0x201,0x202,0x111,0x117)) return@repeat
                val unit = when (word(entry+2)) { 3 -> 2; 4 -> 4; else -> return@repeat }
                val n = long(entry+4)
                if (n !in 1L..64L || tag != 0x14a && n != 1L) return@repeat
                val start = if (n*unit <= 4) entry+8 else long(entry+8)
                if (!valid(start,n*unit)) return@repeat
                for (j in 0L until n) {
                    val pos = start+j*unit
                    val value = if (unit == 2) word(pos).toLong() else long(pos)
                    if (tag == 0x14a) enqueue(value) else tags[tag] = value
                }
            }
            for ((key,len) in listOf(0x201 to 0x202,0x111 to 0x117)) {
                val start = tags[key] ?: continue
                val bytes = tags[len] ?: continue
                if (!valid(start,bytes) || bytes < 4) continue
                f.seek(start)
                if (f.readUnsignedShort() == 0xffd8) result += JpegRange(start,bytes,0,0)
            }
            enqueue(long(at+2+count*12L))
        }
        result.distinct()
    }
}
