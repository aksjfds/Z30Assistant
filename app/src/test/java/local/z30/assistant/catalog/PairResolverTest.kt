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

    @Test fun filteringCannotRemoveAmbiguityOrAddHiddenMembers() {
        val visible = PairResolver.groups(listOf(jpeg,nef,jpeg.copy(key = "other")),Filter(favorite = true),
            mapOf("j" to Rating("j",true),"n" to Rating("n",true)))
        assertEquals(2,visible.size)
        val groups = PairResolver.groups(listOf(jpeg,nef))
        assertEquals(listOf(nef),PairResolver.selected(groups,listOf("n")).single().files)
        assertEquals(2,PairResolver.selected(groups,listOf("j","n")).single().files.size)
    }
    @Test fun localMidnightFallbackAndMissingTimes() {
        val instant = java.time.Instant.parse("2025-01-02T00:30:00Z").toEpochMilli()
        assertEquals("20250101163000",CameraDates.local(instant,java.time.ZoneOffset.ofHours(-8)))
        assertEquals("20250102083000",CameraDates.local(instant,java.time.ZoneOffset.ofHours(8)))
        assertEquals("20250101235959",CameraDates.stamp("20250101T235959",null))
        assertEquals("20250103",CameraDates.stamp("20250230T000000","20250103T235959"))
        assertEquals("",CameraDates.stamp(null,null))
        assertEquals(2,PairResolver.groups(listOf(jpeg.copy(stamp="20250103"),nef.copy(stamp="20250103"))).size)
    }

    @Test fun cacheUsesTrustedIdentityOrSessionAndEvictsByBytes() {
        assertNotEquals(jpeg.thumbKey(),jpeg.copy(key = "other-session").thumbKey())
        val trusted = jpeg.copy(fingerprint = "device:sample")
        assertEquals(trusted.thumbKey(),trusted.copy(key = "new-session").thumbKey())
        val dir = java.nio.file.Files.createTempDirectory("thumbs").toFile()
        try {
            val old = dir.resolve("old").apply { writeBytes(ByteArray(6)); setLastModified(1000) }
            val recent = dir.resolve("new").apply { writeBytes(ByteArray(5)); setLastModified(5000) }
            trimThumbnails(dir,5)
            assertFalse(old.exists())
            assertTrue(recent.exists())
        } finally { dir.deleteRecursively() }
    }
}
