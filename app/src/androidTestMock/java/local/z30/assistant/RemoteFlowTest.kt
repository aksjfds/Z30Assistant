package local.z30.assistant

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import local.z30.assistant.app.MainActivity
import local.z30.assistant.app.Z30Application
import local.z30.assistant.camera.SessionState
import local.z30.assistant.camera.model.HandleScope
import org.junit.*

class RemoteFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = (rule.activity.application as Z30Application).container
    private fun node(tag: String): SemanticsNodeInteraction {
        rule.waitUntil(10000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        return rule.onNodeWithTag(tag)
    }

    @After fun close() { runBlocking { app.sessions.close() } }

    @Test fun notificationExitReleasesRemoteWithoutTriggeringShutter() {
        node("C01.mock").performScrollTo().performClick()
        node("C03.remote").performScrollTo().performClick()
        rule.waitUntil(10000) {
            rule.onAllNodes(hasTestTag("C04.shutter") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        val container = app
        val card = (container.sessions.state.value as SessionState.Ready).device.storage.single()
        val before = runBlocking { container.sessions.handles(card,HandleScope.All) }
        rule.runOnIdle { container.openTransfer.value = true }
        node("T01").assertIsDisplayed()
        rule.waitForIdle()
        runBlocking {
            val next = Any()
            container.transfers.reserveRemote(next)
            try {
                Assert.assertEquals(before,container.sessions.handles(card,HandleScope.All))
            } finally {
                container.transfers.releaseRemote(next)
            }
        }
    }

    @Test fun u02RotationAndRapidTapsDoNotRepeatShot() {
        node("C01.mock").performScrollTo().performClick()
        node("C03.remote").performScrollTo().performClick()
        val card = (app.sessions.state.value as SessionState.Ready).device.storage.single()
        val before = runBlocking { app.sessions.handles(card,HandleScope.All) }
        rule.waitUntil(10000) {
            rule.onAllNodes(hasTestTag("C04.shutter") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        node("C04.shutter").performTouchInput { doubleClick() }
        rule.activityRule.scenario.recreate()
        rule.waitUntil(15000) { rule.onAllNodesWithText("已确认拍摄").fetchSemanticsNodes().isNotEmpty() }
        val after = runBlocking { app.sessions.handles(card,HandleScope.All) }
        Assert.assertEquals(1,(after - before.toSet()).size)
    }
}
