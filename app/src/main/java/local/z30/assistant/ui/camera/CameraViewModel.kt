package local.z30.assistant.ui.camera

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import local.z30.assistant.camera.CameraSessionManager
import local.z30.assistant.camera.UsbCandidate
import local.z30.assistant.camera.model.CameraException
import local.z30.assistant.camera.model.Target

class CameraViewModel(private val sessions: CameraSessionManager) : ViewModel() {
    private val candidates = MutableStateFlow<List<UsbCandidate>>(emptyList())
    val steps = sessions.steps
    val devices = candidates.asStateFlow()
    private var opening: Job? = null

    fun refreshUsb() {
        viewModelScope.launch { candidates.value = sessions.usbDevices() }
    }

    fun connectSample() = connect(Target.Simulated)

    fun connect(target: Target) {
        if (opening?.isActive == true) return
        opening = viewModelScope.launch {
            try {
                sessions.open(target)
            } catch (_: CameraException) {
                // The manager publishes the typed failure with its connection stage.
            }
        }
    }

    fun disconnect() {
        opening?.cancel()
        viewModelScope.launch { sessions.close() }
    }

    companion object {
        fun factory(sessions: CameraSessionManager) = viewModelFactory {
            initializer { CameraViewModel(sessions) }
        }
    }
}
