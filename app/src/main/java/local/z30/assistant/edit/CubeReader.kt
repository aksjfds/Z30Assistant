package local.z30.assistant.edit

import java.io.InputStream
import kotlin.math.*

class CubeReader private constructor(val n: Int,private val min: FloatArray,
    private val max: FloatArray,private val table: FloatArray) {
    private fun axis(i: Int,v: Double) = ((v-min[i])/(max[i].toDouble()-min[i])).coerceIn(0.0,1.0)*(n-1)
    fun sample(r: Double,g: Double,b: Double,out: DoubleArray) {
        val x = axis(0,r)
        val y = axis(1,g)
        val z = axis(2,b)
        out.fill(0.0)
        for (corner in 0..7) {
            var weight = 1.0
            var offset = 0
            for (i in 0..2) {
                val f = when (i) { 0 -> x; 1 -> y; else -> z }
                val high = (corner and (1 shl i)) != 0
                val fract = f-f.toInt()
                weight *= if (high) fract else 1-fract
                offset += minOf(n-1,f.toInt()+if (high) 1 else 0) * when (i) { 0 -> 1; 1 -> n; else -> n*n }
            }
            for (i in 0..2) out[i] += weight*table[offset*3+i]
        }
    }
    companion object {
        const val MAX_BYTES = 32L*1024*1024
        fun checkLength(bytes: Long) {
            require(bytes in 0L..MAX_BYTES) { "LUT 超过 32 MiB" }
        }
        fun read(input: InputStream): CubeReader {
            var size = 0
            var data = FloatArray(0)
            var index = 0
            val low = FloatArray(3)
            val high = FloatArray(3) { 1f }
            val seen = mutableSetOf<String>()
            val space = Regex("\\s+")
            var bytes = 0L
            val line = StringBuilder()
            fun parse() {
                val s = line.toString().substringBefore('#').trim().removePrefix("\u00ef\u00bb\u00bf").trim()
                line.clear()
                if (s.isBlank()) return
                val p = s.split(space)
                fun number(i: Int) = p[i].toFloatOrNull()?.takeIf { it.isFinite() } ?: error("LUT 数值非法")
                val key = p.first()
                if (key in setOf("TITLE","DOMAIN_MIN","DOMAIN_MAX","LUT_3D_SIZE"))
                    require(index == 0 && seen.add(key)) { "LUT 头部重复或位置错误" }
                when (key) {
                    "TITLE" -> require(p.size > 1)
                    "LUT_1D_SIZE" -> error("仅支持 3D .cube，无法读取 1D LUT")
                    "LUT_3D_SIZE" -> {
                        require(p.size == 2)
                        size = p[1].toIntOrNull() ?: 0
                        require(size in 2..65) { "LUT 阶数须为 2–65" }
                        data = FloatArray(3*size*size*size)
                    }
                    "DOMAIN_MIN","DOMAIN_MAX" -> {
                        require(p.size == 4)
                        val dest = if (key == "DOMAIN_MIN") low else high
                        for (i in 0..2) dest[i] = number(i+1)
                    }
                    else -> {
                        require(p.size == 3 && index < data.size) { "LUT 格式或行数错误" }
                        for (i in 0..2) data[index++] = number(i)
                    }
                }
            }
            input.buffered().use { stream ->
                while (true) {
                    val c = stream.read()
                    if (c == -1) break
                    checkLength(++bytes)
                    if (c == 10 || c == 13) parse() else {
                        require(line.length < 65536) { "LUT 行过长" }
                        line.append(c.toChar())
                    }
                }
                parse()
            }
            require(size > 0 && index == data.size) { "LUT 数据不足" }
            require((0..2).all { low[it] < high[it] }) { "LUT 定义域非法" }
            return CubeReader(size,low,high,data)
        }
    }
}
