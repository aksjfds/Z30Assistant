package local.z30.assistant.app

import android.app.Application

class Z30Application : Application() {
    val container by lazy { AppContainer(this) }
}
