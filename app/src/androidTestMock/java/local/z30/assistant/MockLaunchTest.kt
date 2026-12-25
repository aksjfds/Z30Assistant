package local.z30.assistant

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import local.z30.assistant.app.MainActivity
import org.junit.Rule
import org.junit.Test

class MockLaunchTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun simulationLabelIsVisible() {
        rule.onNodeWithText("模拟相机").assertIsDisplayed()
    }
}
