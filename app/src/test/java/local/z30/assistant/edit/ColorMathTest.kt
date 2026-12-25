package local.z30.assistant.edit

import local.z30.assistant.transfer.Images
import org.junit.Assert.*
import org.junit.Test

class ColorMathTest {
    private fun pixel(p: Int,r: EditRecipe) = intArrayOf(p).also { CpuPipeline(r).process(it) }.single()

    @Test fun neutralAndGrayAreStable() {
        val recipe = EditRecipe()
        for (i in 0..255) {
            val p = (i shl 24) or (i shl 16) or ((255-i) shl 8) or 128
            assertEquals(p,pixel(p,recipe))
            val gray = i*0x010101
            assertEquals(gray,pixel(gray,recipe.value(9,100)))
        }
        assertEquals(0x808080,pixel(0,recipe.value(1,50)))
        assertEquals(0x363636,pixel(0xff0000,recipe.copy(style = "黑白")))
        assertEquals(0x0000ff,pixel(0x0000ff,recipe.value(8,120)))
        assertEquals(0x00ff00,pixel(0xff0000,recipe.value(8,120)))
    }
    @Test fun hueSeamAndChannelCurves() {
        val r = EditRecipe().value(8,90)
        val a = pixel(0xff0001,r)
        val b = pixel(0xff0100,r)
        for (shift in listOf(0,8,16))
            assertTrue(kotlin.math.abs(((a ushr shift) and 255)-((b ushr shift) and 255)) < 6)
        val inverted = listOf(Point(0,255),Point(255,0))
        assertEquals(0xaaf020,pixel(0x55f020,r.value(8,0).curve(1,inverted)))
        assertArrayEquals(IntArray(256) { it },lookup(diagonal))
        assertThrows(IllegalArgumentException::class.java) { lookup(diagonal+Point(255,0)) }
    }
    @Test fun directionsAndCrop() {
        val expected = listOf(0 to false,0 to true,180 to false,180 to true,
            90 to true,90 to false,270 to true,270 to false)
        for (i in 1..8) {
            assertEquals(expected[i-1],Images.orientation(i))
            val d = Dimensions(401,303).swap(Images.orientation(i).first/90)
            assertEquals(if (i < 5) 401 else 303,d.w)
        }
        val g = Geometry(0,Crop(.125,.25,.75,1.0))
        assertEquals(g,g.rotate().rotate().rotate().rotate())
        assertEquals(Bounds(1,2,8,10),g.bounds(Dimensions(10,10)))
        val r = EditRecipe(geometry = g)
        assertEquals(Geometry(),r.forItem(false,false).geometry)
        assertEquals(g,r.forItem(false,true).geometry)
    }
    @Test fun historyCommitsOnlyOneGesture() {
        val h = History()
        var draft = h.current
        repeat(50) { draft = draft.value(1,it) }
        h.apply(draft)
        val discarded = draft.copy(geometry = draft.geometry.rotate())
        assertNotEquals(h.current,discarded)
        assertEquals(draft,h.current)
        h.undo()
        assertEquals(EditRecipe(),h.current)
        assertFalse(h.canUndo)
        repeat(35) { h.apply(h.current.value(2,it+1)) }
        repeat(31) { h.undo() }
        assertEquals(5,h.current.values[2])
    }
    @Test fun gpuFailurePermanentlyFallsBack() {
        val gate = PreviewGate()
        assertNull(gate.attempt { error("no context") })
        var calls = 0
        assertNull(gate.attempt { calls++; intArrayOf(1) })
        assertEquals(0,calls)
    }
}
