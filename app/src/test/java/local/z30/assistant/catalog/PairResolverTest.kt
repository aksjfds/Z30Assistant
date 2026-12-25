package local.z30.assistant.catalog

import local.z30.assistant.data.Rating
import org.junit.Assert.*
import org.junit.Test

class PairResolverTest {
    private val jpeg = MediaEntry("j","a","device",1,1,"DCIM","sample.JPG","20250102120000",
        Kind.JPEG, 24, 640, 424, false, null, 0x3801)
    private val nef = jpeg.copy(key = "n", handle = 2, name = "sample.NEF", kind = Kind.NEF)

    @Test fun u04FilterBeforeGroupingAndExpandOnlyVisibleFiles() {
        val pair = listOf(jpeg, nef)
        assertEquals(listOf(jpeg), PairResolver.groups(pair).single().expand(Kind.JPEG))
        assertEquals(pair, PairResolver.groups(pair).single().expand(null))
        assertEquals(listOf(nef), PairResolver.groups(pair, Filter(Kind.NEF)).single().expand(Kind.JPEG))
        assertEquals(nef, PairResolver.groups(pair, Filter(favorite = true, stars = 4),
            mapOf("n" to Rating("n",true,4))).single().cover)
    }
    @Test fun ambiguousMatchesNeverMerge() {
        for (other in listOf(nef.copy(directory = "OTHER"), nef.copy(storage = 2), nef.copy(epoch = "b"),
            nef.copy(stamp = ""), nef.copy(stamp = "20250102120001")))
            assertEquals(2, PairResolver.groups(listOf(jpeg, other)).size)
        assertEquals(3, PairResolver.groups(listOf(jpeg, jpeg.copy(key = "2"), nef)).size)
        assertEquals("2025-01-02", jpeg.day())
    }
}
