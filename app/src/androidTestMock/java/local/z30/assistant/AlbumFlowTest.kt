package local.z30.assistant

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.*
import kotlinx.coroutines.runBlocking
import local.z30.assistant.app.*
import local.z30.assistant.camera.SessionState
import local.z30.assistant.camera.model.*
import local.z30.assistant.catalog.*
import local.z30.assistant.transfer.*
import local.z30.assistant.ui.theme.CameraTheme
import local.z30.assistant.ui.transfer.*
import androidx.compose.ui.semantics.SemanticsProperties
import org.junit.*
import org.junit.Assert.*

class AlbumFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = (rule.activity.application as Z30Application).container
    private fun node(tag: String): SemanticsNodeInteraction {
        rule.waitUntil(30_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        return rule.onNodeWithTag(tag)
    }
    private fun album(kind: String) {
        node("C01.mock").performScrollTo().performClick()
        node("C03.browse").performScrollTo().performClick()
        node("format.$kind").performClick()
        rule.waitUntil(30_000) { app.catalog.state.value.let { it.online && !it.scanning && it.files.size == 2000 } }
    }
    @After fun disconnect() { runBlocking { app.sessions.close() } }

    @Test fun u04NefSelectionSurvivesCancelAndComparison() {
        album("NEF")
        node("A01.file.2000").performTouchInput { longClick() }
        node("A02.download").performScrollTo().performClick()
        rule.onNodeWithText("查看文件清单").performScrollTo().performClick()
        rule.onNodeWithText("SAMPLE_1400.NEF", substring = true).assertExists()
        rule.onNodeWithText(".JPG", substring = true).assertDoesNotExist()
        rule.activityRule.scenario.recreate()
        node("T02").assertExists()
        rule.onNodeWithText("SAMPLE_1400.NEF",substring = true).assertExists()
        rule.onNodeWithText(".JPG",substring = true).assertDoesNotExist()
        rule.onAllNodesWithText("取消").onLast().performClick()
        node("A01.file.1999").performClick()
        rule.onNodeWithText("对比").performScrollTo().performClick()
        node("A04").assertIsDisplayed()
        val description = SemanticsProperties.StateDescription
        rule.waitUntil(10000) {
            rule.onAllNodesWithContentDescription("SAMPLE_1400.NEF").fetchSemanticsNodes().isNotEmpty()
        }
        node("A04.pane.0").performTouchInput { doubleClick() }
        val enlarged = SemanticsMatcher.expectValue(description,"缩放 2.0，偏移 0.0，0.0")
        node("A04.pane.0").assert(enlarged)
        node("A04.pane.1").assert(enlarged)
        rule.activityRule.scenario.recreate()
        node("A04.pane.1").assert(enlarged)
        rule.onNodeWithText("复位").performClick()
        val reset = SemanticsMatcher.expectValue(description,"缩放 1.0，偏移 0.0，0.0")
        node("A04.pane.0").assert(reset)
        node("A04.pane.1").assert(reset)
        rule.onNodeWithText("完成").performClick()
        rule.onNodeWithText("下载所选 2 组").assertExists()
    }

    @Test fun u05BackFromConfirmationDoesNotRemoveTheFile() {
        album("JPEG")
        val epoch = (app.sessions.state.value as SessionState.Ready).device.epoch
        val ref = ObjectRef(epoch,1u,1800u)
        val before = runBlocking { app.sessions.info(ref) }
        node("A01.file.1800").performClick()
        node("A03.more").performScrollTo().performClick()
        node("A03.delete").performClick()
        node("A05.pick.1800").assertIsOff().performClick()
        node("A05.next").performClick()
        node("A05.confirm").assertIsEnabled()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        rule.waitUntil(5000) { rule.onAllNodesWithTag("A05.confirm").fetchSemanticsNodes().isEmpty() }
        assertEquals(before,runBlocking { app.sessions.info(ref) })
    }

    @Test fun u05RecreationInvalidatesFinalConfirmation() {
        album("JPEG")
        val device = (app.sessions.state.value as SessionState.Ready).device
        val ref = ObjectRef(device.epoch,1u,1800u)
        val before = runBlocking { app.sessions.info(ref) }
        node("A01.file.1800").performClick()
        node("A03.more").performScrollTo().performClick()
        node("A03.delete").performClick()
        node("A05.next").assertIsNotEnabled()
        node("A05.pick.1800").assertIsOff().performClick()
        node("A05.next").performClick()
        node("A05.confirm").assertExists()
        rule.activityRule.scenario.recreate()
        rule.onNodeWithTag("A05.confirm").assertDoesNotExist()
        assertEquals(before, runBlocking { app.sessions.info(ref) })
    }

    @Test fun cachedThumbnailRepairsOnceOnlineAndIsReusableOffline() {
        album("JPEG")
        val container = app
        val entry = container.catalog.state.value.files.first { it.kind == Kind.JPEG }
        val dir = java.io.File(rule.activity.cacheDir,java.util.UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val corrupt = dir.resolve(entry.thumbKey()+".1").apply { writeText("damaged") }
            runBlocking {
                val store = ThumbnailStore(dir,container.sessions)
                assertNull(store.load(entry,false))
                assertFalse(corrupt.exists())
                corrupt.writeText("damaged")
                assertNotNull(store.load(entry,true))
                assertNotNull(ThumbnailStore(dir,container.sessions).load(entry,false))
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun imageRegionCompressionAndCleanup() {
        val files = PreviewFiles(rule.activity.cacheDir)
        val source = files.newFile()
        try {
            val map = Bitmap.createBitmap(3200, 1600, Bitmap.Config.ARGB_8888)
            source.outputStream().use { check(map.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            map.recycle()
            val hash = source.inputStream().sha()
            val reader = checkNotNull(files.open(source, false) {})
            val part = checkNotNull(reader.region(.25f, .25f, .75f, .75f))
            assertEquals(1600, part.bitmap.width)
            val output = Images.compress(source)
            try {
                val bitmap = BitmapFactory.decodeFile(output.path)
                assertEquals(2048, bitmap.width)
                assertEquals(1024, bitmap.height)
                assertEquals(hash, source.inputStream().sha())
            } finally { output.delete() }
        } finally { files.close() }
        assertFalse(source.exists())
    }
}

class PendingTransferUiTest {
    @get:Rule val rule = createComposeRule()
    @Test fun u06PauseAndUnverifiedAreNotSuccess() {
        val source = MediaEntry("item","id","camera",1,1,"DCIM","IMG.JPG","20250101",
            Kind.JPEG,100,7,9,false,null,0x3801)
        val item = TransferTask.create("batch",0,source,"folder",false)
        val row = androidx.compose.runtime.mutableStateOf(item.next(Phase.Copying))
        rule.setContent {
            CameraTheme {
                androidx.compose.foundation.layout.Column {
                    PauseAction(row.value.pauseRequested) { row.value = row.value.copy(pauseRequested = it) }
                    if (row.value.phase == Phase.WaitingPermission) AuthorizeAction {
                        row.value = QueuePolicy.relocate(row.value,"restored")
                    }
                    TaskRow(row.value, 50) {}
                    TaskRow(item.next(Phase.NeedsReview), 100) {}
                }
            }
        }
        rule.onNodeWithTag("T01.pause").performClick()
        rule.onNodeWithText("本文件完成后将暂停").assertExists()
        rule.runOnIdle { row.value = row.value.next(Phase.WaitingPermission) }
        rule.onNodeWithTag("T03.authorize").performClick()
        rule.runOnIdle {
            assertEquals(Phase.Paused,row.value.phase)
            assertEquals("restored",row.value.destination)
            assertTrue(row.value.pauseRequested)
            assertEquals(2,row.value.attempt)
        }
        rule.onNodeWithText("未计为成功", substring = true).assertExists()
        rule.onNodeWithText("已保存", substring = true).assertDoesNotExist()
    }
}
