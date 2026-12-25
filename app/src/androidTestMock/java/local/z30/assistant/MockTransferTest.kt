package local.z30.assistant

import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import local.z30.assistant.app.MainActivity
import local.z30.assistant.app.Z30Application
import local.z30.assistant.transfer.*
import org.junit.*
import org.junit.Assert.*

class MockTransferTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = (rule.activity.application as Z30Application).container
    private fun waitFor(tag: String) {
        rule.waitUntil(30000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }
    @After fun disconnect() { runBlocking { app.sessions.close() } }

    @Test fun jpegFromAlbumToVerifiedHistory() {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 29)
        val before = runBlocking { app.database.tasks().all().map { it.taskId }.toSet() }
        rule.onNodeWithTag("C01.mock").performScrollTo().performClick()
        waitFor("C03")
        rule.onNodeWithTag("C03.browse").performScrollTo().performClick()
        waitFor("A01")
        waitFor("format.JPEG")
        rule.onNodeWithTag("format.JPEG").performClick()
        waitFor("A01.file.1800")
        rule.onNodeWithTag("A01.file.1800").performTouchInput { longClick() }
        rule.onNodeWithTag("A02.download").performScrollTo().performClick()
        waitFor("T02.confirm")
        rule.waitUntil(5000) { rule.onAllNodes(hasTestTag("T02.confirm") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("T02.confirm").performClick()
        waitFor("T01")
        rule.waitUntil(30000) { app.transfers.tasks.value.any { it.taskId !in before && it.phase.terminal() } }
        val task = app.transfers.tasks.value.single { it.taskId !in before }
        assertTrue(task.phase in setOf(Phase.Done, Phase.Skipped))
        val uri = Uri.parse(checkNotNull(task.uri))
        val resolver = rule.activity.contentResolver
        assertEquals(task.outputHash, checkNotNull(resolver.openInputStream(uri)).sha())
        assertEquals(task.inputHash, task.outputHash)
        rule.onNodeWithTag("T01.history").performClick()
        rule.onAllNodesWithText(task.filename()).onFirst().performClick()
        waitFor("T03")
        rule.onNodeWithText(uri.toString()).assertExists()
        waitFor("T03.edit")
        rule.onNodeWithTag("T03.edit").performScrollTo().performClick()
        waitFor("E02")
        rule.onNodeWithText("亮度").performClick()
        rule.onNodeWithTag("E03.slider").performTouchInput { swipeRight() }
        rule.runOnIdle { app.openTransfer.value = true }
        rule.onNodeWithText("放弃未导出的修改？").assertExists()
        rule.onNodeWithText("继续编辑").performClick()
        rule.onNodeWithTag("E02").assertExists()
        rule.onNodeWithText("撤销").assertIsEnabled()
        rule.onNodeWithText("导出").performClick()
        waitFor("E06.export")
        rule.waitUntil(5000) { rule.onAllNodes(hasTestTag("E06.export") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("E06.export").performClick()
        rule.activityRule.scenario.recreate()
        rule.waitUntil(30000) { rule.onAllNodesWithText("全部导出完成").fetchSemanticsNodes().isNotEmpty() }
        val edited = runBlocking { app.database.tasks().all() }.single { it.taskId !in before && it.taskId != task.taskId }
        assertEquals(Phase.Done,edited.phase)
        assertNotEquals(task.uri,edited.uri)
        assertEquals(task.outputHash,checkNotNull(resolver.openInputStream(uri)).sha())
        val output = Uri.parse(checkNotNull(edited.uri))
        assertEquals(edited.outputHash,checkNotNull(resolver.openInputStream(output)).sha())
        rule.onNodeWithText("完成").performClick()
        waitFor("T03")
        rule.onNodeWithText(uri.toString()).assertExists()
    }
}
