package local.z30.assistant

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import local.z30.assistant.app.MainActivity
import local.z30.assistant.app.Z30Application
import local.z30.assistant.camera.SessionState
import local.z30.assistant.ui.camera.CameraScreen
import local.z30.assistant.ui.theme.CameraTheme
import androidx.compose.ui.test.junit4.createComposeRule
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

    @Suppress("DEPRECATION")
    @Test fun u01MockHasNoRealPermissionOrService() {
        val ctx = rule.activity
        val info = ctx.packageManager.getPackageInfo(ctx.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS or android.content.pm.PackageManager.GET_SERVICES)
        val real = setOf("RECORD_AUDIO","POST_NOTIFICATIONS","FOREGROUND_SERVICE_CONNECTED_DEVICE","CHANGE_NETWORK_STATE")
        assertEquals(emptyList<String>(),info.requestedPermissions.orEmpty().filter { it.substringAfterLast('.') in real })
        assertEquals(0,info.services.orEmpty().count { it.name.endsWith(".transfer.TransferService") })
        rule.onNodeWithTag("C01.mock").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithTag("C03").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("C03.disconnect").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithTag("C01").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun u01ConnectAndDisconnect() {
        rule.onNodeWithTag("C01.mock").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithTag("C03").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("模拟相机").assertIsDisplayed()
        rule.onNodeWithTag("C03.disconnect").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithTag("C01").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("C01.mock").assertExists()
    }

    @Test fun emptyStatesReturnToCamera() {
        openTab("transfer", "T01")
        rule.onNodeWithTag("T01.continue").performScrollTo().performClick()
        rule.onNodeWithTag("A01.continue").performScrollTo().performClick()
        rule.onNodeWithTag("C01").assertIsDisplayed()
    }
}

class ConnectionStopTest {
    @get:Rule val rule = createComposeRule()

    @Test fun u01StopDuringRetry() {
        var stops = 0
        rule.setContent {
            CameraTheme {
                CameraScreen(true, {}, {}, SessionState.Retrying(2), onDisconnect = { stops++ })
            }
        }
        rule.onNodeWithTag("connection.stop").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, stops) }
    }
}
