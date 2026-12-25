package local.z30.assistant.camera

import android.content.Context

object CameraFactory {
    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context): CameraPort = createPort()

    internal fun createPort(): CameraPort = UnavailableCameraPort(simulated = false)
}
