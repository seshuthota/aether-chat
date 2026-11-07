package dev.aether.chatapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.aether.chatapp.ui.AetherChatTheme
import dev.aether.chatapp.ui.ChatScreen
import dev.aether.chatapp.ui.LibraryScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AetherChatTheme {
                var screen by rememberSaveable { mutableStateOf("chat") }
                if (screen == "library") {
                    LibraryScreen(onBack = { screen = "chat" })
                } else {
                    ChatScreen(onOpenLibrary = { screen = "library" })
                }
            }
        }
    }
}
