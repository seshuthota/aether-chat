package dev.aether.chatapp

import android.app.Application
import dev.aether.chatapp.core.engine.EngineHost
import java.io.File

/** Process-wide objects. The engine session outlives screens and rotation. */
class AppContainer(filesDir: File) {
    val engine = EngineHost(filesDir)
}

class AetherChatApp : Application() {
    val container: AppContainer by lazy { AppContainer(filesDir) }
}
