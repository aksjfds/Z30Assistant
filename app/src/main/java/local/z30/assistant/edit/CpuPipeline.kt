package local.z30.assistant.edit

import kotlin.math.*

// Single worker per instance. Scratch channels are reused across every pixel.
class CpuPipeline(private val recipe: EditRecipe,private val cube: CubeReader? = null) {
    private val v = recipe.values
    private val tables = recipe.curves.map(::lookup)
    private val curve = recipe.curves.any { it != diagonal }
    private val hsl = v.drop(8).any { it != 0 }
    private val balance = v[0] != 0 || (4..7).any { v[it] != 0 }
    private val basic = (1..3).any { v[it] != 0 }
    private val rgb = DoubleArray(3)
    private val candidate = DoubleArray(3)
    private val gains = gain(v[6]/100.0,v[7]/100.0,v[0]/10.0)
    private val styleGain = gain(if (recipe.style == "暖色") 0.35 else 0.2,0.0,0.0)
    private val useStyle = recipe.style.isNotEmpty() && recipe.strength != 0
    init { require(recipe.style in listOf("","黑白","暖色","复古") || cube != null) { "缺少 LUT，请重新导入相同内容" } }

    private fun gain(t: Double,m: Double,ev: Double) = doubleArrayOf(
        2.0.pow(ev+0.3*t+0.1*m),2.0.pow(ev-0.2*m),2.0.pow(ev-0.3*t+0.1*m))
    private fun byte(x: Double) = (x.coerceIn(0.0,1.0)*255).roundToInt()
    private fun quant(x: Double) = byte(x)/255.0
    private fun light(c: DoubleArray,g: DoubleArray,s: Double = 0.0,h: Double = 0.0) {
        for (i in 0..2) c[i] = linear[byte(c[i])]*g[i]
        val y = (0.2126*c[0]+0.7152*c[1]+0.0722*c[2]).coerceIn(0.0,1.0)
        val boost = if (s == 0.0 && h == 0.0) 1.0 else 2.0.pow(s*(1-y)*(1-y)+h*y*y)
        for (i in 0..2) {
            val x = (c[i]*boost).coerceIn(0.0,1.0)
            c[i] = quant(if (x <= 0.0031308) x*12.92 else 1.055*x.pow(1/2.4)-0.055)
        }
    }
    private fun adjust(c: DoubleArray,b: Double,k: Double,q: Double) {
        if (b != 0.0) for (i in 0..2) c[i] = quant(c[i]+b)
        if (k != 1.0) for (i in 0..2) c[i] = quant((c[i]-0.5)*k+0.5)
        if (q != 1.0) {
            val gray = 0.2125*c[0]+0.7154*c[1]+0.0721*c[2]
            for (i in 0..2) c[i] = quant(gray+q*(c[i]-gray))
        }
    }
    private fun zones(c: DoubleArray) {
        val r = c[0]; val g = c[1]; val b = c[2]
        val hi = maxOf(r,g,b); val lo = minOf(r,g,b)
        val d = hi-lo
        if (d == 0.0) return
        val hue = (360+60*when (hi) { r -> (g-b)/d; g -> (b-r)/d+2; else -> (r-g)/d+4 })%360
        val a = (hue/45).toInt()
        val f = hue/45-a
        fun offset(i: Int) = v[8+3*a+i]*(1-f)+v[8+3*((a+1)%8)+i]*f
        val l = (hi+lo)/2
        val sat = (d/(1-abs(2*l-1))+offset(1)/100).coerceIn(0.0,1.0)
        val lum = (l+offset(2)/100).coerceIn(0.0,1.0)
        val h = (hue+offset(0)+360)%360/30
        val amp = sat*min(lum,1-lum)
        for (i in 0..2) {
            val k = (h+when (i) { 0 -> 0; 1 -> 8; else -> 4 })%12
            c[i] = quant(lum-amp*minOf(k-3,9-k,1.0).coerceAtLeast(-1.0))
        }
    }
    private fun finish(c: DoubleArray) {
        if (hsl) zones(c)
        if (curve) for (i in 0..2) c[i] = tables[i+1][tables[0][byte(c[i])]]/255.0
        if (!useStyle) return
        c.copyInto(candidate)
        when (recipe.style) {
            "黑白" -> adjust(candidate,0.0,1.0,0.0)
            "暖色" -> { light(candidate,styleGain); adjust(candidate,0.0,1.0,1.08) }
            "复古" -> { light(candidate,styleGain); adjust(candidate,0.0,0.9,0.78) }
            else -> checkNotNull(cube).sample(c[0],c[1],c[2],candidate)
        }
        val alpha = recipe.strength/100.0
        for (i in 0..2) c[i] = c[i]*(1-alpha)+candidate[i].coerceIn(0.0,1.0)*alpha
    }

    fun process(data: IntArray,count: Int = data.size,before: Boolean = true,
                middle: Boolean = true,after: Boolean = true,active: () -> Unit = {}) {
        if (!(before && balance || middle && basic || after && (curve || hsl || useStyle))) return
        for (i in 0 until count) {
            if (i%4096 == 0) active()
            val p = data[i]
            for (j in 0..2) rgb[j] = ((p ushr (16-j*8)) and 255)/255.0
            if (before && balance) light(rgb,gains,v[5]/100.0,v[4]/100.0)
            if (middle && basic) adjust(rgb,v[1]/100.0,1+v[2]/100.0,1+v[3]/100.0)
            if (after) finish(rgb)
            data[i] = (p and -0x1000000) or (byte(rgb[0]) shl 16) or (byte(rgb[1]) shl 8) or byte(rgb[2])
        }
    }
    companion object {
        private val linear = DoubleArray(256) {
            val x = it/255.0
            if (x <= 0.04045) x/12.92 else ((x+0.055)/1.055).pow(2.4)
        }
    }
}
