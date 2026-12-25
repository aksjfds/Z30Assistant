package local.z30.assistant

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import local.z30.assistant.app.MainActivity
import local.z30.assistant.app.Z30Application
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MockLaunchTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun openTab(route: String, tag: String) {
        rule.onNodeWithTag("tab.$route").performClick()
        rule.onNodeWithTag(tag).assertIsDisplayed()
        rule.onNodeWithText("模拟相机").assertIsDisplayed()
    }

    @Test fun fourRootsAndReselectionDoNotStartConnections() {
        val manager = (rule.activity.application as Z30Application).container.sessions
        val initial = manager.state.value
        rule.onNodeWithTag("C01").assertIsDisplayed()
        openTab("album", "A01")
        openTab("transfer", "T01")
        openTab("edit", "E01")
        openTab("edit", "E01")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("C01").assertIsDisplayed()
        rule.activityRule.scenario.recreate()
        rule.onNodeWithText("模拟相机").assertIsDisplayed()
        assertEquals(initial, manager.state.value)
    }

    @Test fun unavailableConnectionNoticeDismissesWithoutNavigation() {
        rule.onNodeWithTag("C01.mock").performScrollTo().performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.mock_pending)).assertIsDisplayed()
        rule.onNodeWithText("知道了").performClick()
        rule.onNodeWithTag("C01").assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.mock_pending)).assertDoesNotExist()
    }

    @Test fun emptyStatesReturnToCamera() {
        openTab("transfer", "T01")
        rule.onNodeWithTag("T01.continue").performScrollTo().performClick()
        rule.onNodeWithTag("A01.continue").performScrollTo().performClick()
        rule.onNodeWithTag("C01").assertIsDisplayed()
    }
}
