package local.z30.assistant

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import local.z30.assistant.app.MainActivity
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test

class GuideNavigationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun guideBackReturnsToCameraWithoutPermissionRequests() {
        assumeFalse(rule.activity.packageName.endsWith(".mock"))
        for (method in listOf(R.string.usb, R.string.wifi)) {
            rule.onNodeWithText(rule.activity.getString(method)).performScrollTo().performClick()
            rule.onNodeWithTag("C02").assertIsDisplayed()
            rule.onNodeWithTag("tab.camera").assertDoesNotExist()
            rule.onNodeWithTag("C02.back").performScrollTo().performClick()
            rule.onNodeWithTag("C01").assertIsDisplayed()
        }
    }
}
