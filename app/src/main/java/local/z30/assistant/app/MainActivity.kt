package local.z30.assistant.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import local.z30.assistant.ui.theme.CameraTheme

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        openTransfer(intent)
    }
    private fun openTransfer(intent: android.content.Intent) {
        if (intent.action == "local.z30.assistant.TRANSFER") {
            val app = (application as Z30Application).container
            app.transfers.focus.value = local.z30.assistant.transfer.TaskAddress(
                intent.getStringExtra("batch").orEmpty(), intent.getStringExtra("task").orEmpty(),
                intent.getIntExtra("attempt", 0))
            app.openTransfer.value = true
            intent.action = null
        }
    }
    private val jobs get() = (application as Z30Application).container.transfers
    override fun onStart() {
        super.onStart()
        jobs.visible = true
    }
    override fun onStop() {
        if (!isChangingConfigurations) jobs.visible = false
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openTransfer(intent)
        enableEdgeToEdge()
        val container = (application as Z30Application).container
        setContent { CameraTheme { Z30Navigation(container) } }
    }
}
