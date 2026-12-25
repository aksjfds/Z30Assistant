package local.z30.assistant.edit

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable data class Point(val x: Int,val y: Int)
val diagonal = listOf(Point(0,0),Point(255,255))

fun lookup(points: List<Point>): IntArray {
    require(points.first().x == 0 && points.last().x == 255 && points.all { it.y in 0..255 })
    val table = IntArray(256)
    for ((a,b) in points.zipWithNext()) {
        require(b.x > a.x && b.x <= 255)
        for (x in a.x..b.x) table[x] = (a.y+(x-a.x)*(b.y-a.y).toDouble()/(b.x-a.x)).roundToInt()
    }
    return table
}

@Serializable data class Dimensions(val w: Int,val h: Int) {
    init { require(w > 0 && h > 0) }
    fun swap(turns: Int) = if (turns%2 == 0) this else Dimensions(h,w)
    fun scaled(factor: Int) = Dimensions(max(1,w/factor),max(1,h/factor))
    override fun toString() = "$w × $h"
}
data class Bounds(val left: Int,val top: Int,val right: Int,val bottom: Int) {
    val size get() = Dimensions(right-left,bottom-top)
}
@Serializable data class Crop(val l: Double = 0.0,val t: Double = 0.0,
                            val r: Double = 1.0,val b: Double = 1.0) {
    init { require(l >= 0 && t >= 0 && r <= 1 && b <= 1 && l < r && t < b) }
    fun rotated() = Crop(1-b,l,1-t,r)
    fun bounds(d: Dimensions) = Bounds(floor(l*d.w).toInt(),floor(t*d.h).toInt(),
        ceil(r*d.w).toInt(),ceil(b*d.h).toInt())
    fun fitted(ratio: Double): Crop {
        val w = min(r-l,(b-t)*ratio)
        val h = min(b-t,w/ratio)
        return Crop(max(0.0,(l+r-w)/2),max(0.0,(t+b-h)/2),min(1.0,(l+r+w)/2),min(1.0,(t+b+h)/2))
    }
}

@Serializable data class Geometry(val turns: Int = 0,val crop: Crop = Crop()) {
    fun rotate() = Geometry((turns+1)%4,crop.rotated())
    fun bounds(d: Dimensions) = crop.bounds(d.swap(turns))
}

// UI ticks: EV in tenths, hue in degrees, all other amounts in percent.
@Serializable data class EditRecipe(
    val values: List<Int> = List(32) { 0 },
    val curves: List<List<Point>> = List(4) { diagonal },
    val geometry: Geometry = Geometry(),
    val style: String = "",
    val strength: Int = 100
) {
    init {
        require(values.size == 32 && values.indices.all { abs(values[it].toLong()) <= limit(it) })
        require(curves.size == 4 && strength in 0..100 && geometry.turns in 0..3)
        curves.forEach { lookup(it) }
    }
    fun value(i: Int,n: Int) = copy(values = values.toMutableList().apply { set(i,n) })
    fun curve(i: Int,points: List<Point>) = copy(curves = curves.toMutableList().apply { set(i,points) })
    fun preset() = copy(geometry = Geometry())
    fun forItem(sample: Boolean,sync: Boolean) = if (sample || sync) this else preset()
    companion object {
        fun limit(i: Int) = when {
            i == 0 -> 30
            i >= 8 && (i-8)%3 == 0 -> 180
            else -> 100
        }
    }
}

class History {
    private val stack = ArrayDeque<EditRecipe>()
    var current = EditRecipe()
        private set
    val canUndo get() = stack.isNotEmpty()
    fun apply(next: EditRecipe) {
        if (next == current) return
        if (stack.size == 30) stack.removeFirst()
        stack.addLast(current)
        current = next
    }
    fun undo() { if (canUndo) current = stack.removeLast() }
}
