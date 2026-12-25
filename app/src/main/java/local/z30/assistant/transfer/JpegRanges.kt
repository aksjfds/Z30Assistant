package local.z30.assistant.transfer

import java.io.File
import java.io.RandomAccessFile

data class JpegRange(val offset: Long, val length: Long, val width: Int, val height: Int) {
    fun copy(source: File, destination: File, active: () -> Unit = {}) {
        RandomAccessFile(source, "r").use { input ->
            input.seek(offset)
            destination.outputStream().use { out ->
                val block = ByteArray(65536)
                var left = length
                while (left > 0) {
                    active()
                    val n = minOf(left, block.size.toLong()).toInt()
                    input.readFully(block, 0, n)
                    out.write(block, 0, n)
                    left -= n
                }
            }
        }
    }
}

object JpegRanges {
    // Offsets instead of a whole RAW or JPEG allocation. Skip APP/EXIF segments by
    // their declared length so a nested EXIF thumbnail cannot terminate the outer image.
    fun largest(file: File, active: () -> Unit = {}): JpegRange? {
        val block = ByteArray(65536)
        var best: JpegRange? = null
        RandomAccessFile(file, "r").use { input ->
            val end = input.length()
            var pos = 0L
            var base = -1L
            var valid = 0
            fun read(): Int {
                if (pos >= end) return -1
                if (base < 0 || pos !in base until base + valid) {
                    active()
                    input.seek(pos)
                    base = pos
                    valid = input.read(block)
                    if (valid <= 0) return -1
                }
                return block[(pos++ - base).toInt()].toInt() and 255
            }
            fun word() = (read() shl 8) or read()
            var start = -1L
            var width = 0
            var height = 0
            var scan = false
            while (pos < end) {
                if (read() != 255) continue
                var mark = read()
                while (mark == 255) mark = read()
                when {
                    mark == 216 -> { start = pos - 2; width = 0; height = 0; scan = false }
                    start < 0 || mark <= 1 || mark in 208..215 -> continue
                    mark == 217 -> {
                        val pixels = width.toLong() * height
                        val previous = best
                        if (scan && pixels > 0 && (previous == null || pixels > previous.width.toLong() * previous.height))
                            best = JpegRange(start, pos - start, width, height)
                        start = -1L
                    }
                    else -> {
                        val size = word()
                        val next = pos + size - 2
                        if (size < 2 || next > end) { start = -1L; continue }
                        if (mark in 192..195 && size >= 8) {
                            read()
                            height = word()
                            width = word()
                        }
                        if (mark == 218) scan = true
                        pos = next
                    }
                }
            }
        }
        return best
    }
}
