package local.z30.assistant.ui.camera

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import local.z30.assistant.R
import local.z30.assistant.camera.CameraSessionManager
import local.z30.assistant.camera.model.*

class CameraViewModel(private val sessions: CameraSessionManager) : ViewModel() {
    private val message = MutableStateFlow<Int?>(null)
    val notice = message.asStateFlow()
    private var opening = false

    fun dismiss() { message.value = null }

    fun connectSample() {
        if (!sessions.simulated || opening || message.value != null) return
        opening = true
        viewModelScope.launch {
            try {
                sessions.open(Target.Simulated)
            } catch (e: CameraException) {
                message.value = when (e.error) {
                    CameraError.Unsupported -> R.string.mock_pending
                    CameraError.WrongTarget -> R.string.wrong_target
                    else -> R.string.connection_failed
                }
            } finally {
                opening = false
            }
        }
    }

    companion object {
        fun factory(sessions: CameraSessionManager) = viewModelFactory {
            initializer { CameraViewModel(sessions) }
        }
    }
}
