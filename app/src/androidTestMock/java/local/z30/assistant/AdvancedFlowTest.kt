package local.z30.assistant

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import local.z30.assistant.app.MainActivity
import local.z30.assistant.app.Z30Application
import local.z30.assistant.camera.SessionState
import local.z30.assistant.camera.model.HandleScope
import org.junit.*

class AdvancedFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = (rule.activity.application as Z30Application).container
    private fun page(tag: String) {
        rule.waitUntil(10000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }
    @After fun close() { runBlocking { app.sessions.close() } }

    @Test fun u03OfflineComposition() {
        page("C01.mock")
        rule.onNodeWithText("高级拍摄").performScrollTo().performClick()
        page("S01")
        rule.onNodeWithText("星轨合成").performScrollTo().performClick()
        page("S04")
        rule.onNodeWithText("选择本地 JPEG").performScrollTo().assertIsEnabled()
        Assert.assertFalse(app.sessions.state.value is SessionState.Ready)
    }

    @Test fun u03ZeroRotationAndStop() {
        page("C01.mock")
        rule.onNodeWithTag("C01.mock").performScrollTo().performClick()
        page("C03.remote")
        val card = (app.sessions.state.value as SessionState.Ready).device.storage.single()
        val before = runBlocking { app.sessions.handles(card,HandleScope.All) }
        rule.onNodeWithText("高级拍摄").performScrollTo().performClick()
        page("S01")
        rule.onNodeWithText("间隔拍摄").performScrollTo().performClick()
        page("S02")
        rule.onNodeWithTag("S02.seconds").performTextReplacement("0")
        rule.onNodeWithText("开始间隔拍摄").assertIsNotEnabled()
        rule.onNodeWithTag("S02.seconds").performTextReplacement("60")
        rule.onNodeWithText("开始间隔拍摄").performClick()
        rule.waitUntil(15000) { rule.onAllNodesWithText("已拍 1").fetchSemanticsNodes().isNotEmpty() }
        rule.activityRule.scenario.recreate()
        page("S03")
        rule.onNodeWithText("已拍 1").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        page("C03.remote")
        val after = runBlocking { app.sessions.handles(card,HandleScope.All) }
        Assert.assertEquals(1,(after-before.toSet()).size)
    }
}
