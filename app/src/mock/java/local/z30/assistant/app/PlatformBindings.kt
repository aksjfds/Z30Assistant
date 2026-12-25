package local.z30.assistant.app

import local.z30.assistant.shoot.AudioInput
import local.z30.assistant.transfer.TransferExecutor

object PlatformBindings {
    fun audio(): AudioInput = UnavailableInputs("mock")
    fun transfers(): TransferExecutor = UnavailableInputs("mock")
}
