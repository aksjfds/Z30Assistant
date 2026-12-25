package local.z30.assistant.edit

import org.junit.Assert.*
import org.junit.Test

class CubeReaderTest {
    private val header = "TITLE \"demo\"\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\nLUT_3D_SIZE 2 # test\n"
    private fun rows(swap: Boolean) = (0..7).joinToString("\n") {
        val r = it and 1; val g = (it shr 1) and 1; val b = it shr 2
        if (swap) "$b $g $r" else "$r $g $b"
    }
    private fun read(text: String) = CubeReader.read(text.byteInputStream())
    @Test fun identityAndMix() {
        val identity = read(header+rows(false))
        val rgb = DoubleArray(3)
        identity.sample(.24,.55,1.0,rgb)
        assertArrayEquals(doubleArrayOf(.24,.55,1.0),rgb,1e-6)
        val swap = read(header+rows(true))
        for ((strength,expected) in mapOf(0 to 0xff0000,50 to 0x800080,100 to 0x0000ff)) {
            val data = intArrayOf(0xff0000)
            CpuPipeline(EditRecipe(style = "cube",strength = strength),swap).process(data)
            assertEquals(expected,data[0])
        }
    }
    @Test fun rejectsInvalidWithoutChangingRecipe() {
        CubeReader.checkLength(32L*1024*1024)
        assertThrows(IllegalArgumentException::class.java) { CubeReader.checkLength(32L*1024*1024+1) }
        val h = History()
        h.apply(EditRecipe(style = "暖色"))
        val input = header+rows(false)
        for (bad in listOf("LUT_1D_SIZE 2","LUT_3D_SIZE 66","LUT_3D_SIZE 1",input+"\n1 2 3",
            header+"0 0 1",input.replace("0 0 0","NaN 0 0"),input.replace("MAX 1","MAX 0"))) {
            assertTrue(runCatching { read(bad); h.apply(EditRecipe()) }.isFailure)
            assertEquals("暖色",h.current.style)
        }
        assertThrows(IllegalArgumentException::class.java) { CpuPipeline(EditRecipe(style = "missing")) }
    }
}
