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
import dev.aether.chatapp.ui.ChatsScreen
import dev.aether.chatapp.ui.LibraryScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AetherChatTheme {
                var route by rememberSaveable { mutableStateOf("chats") }
                when {
                    route == "library" -> LibraryScreen(onBack = { route = "chats" })
                    route.startsWith("chat:") -> {
                        val id = route.removePrefix("chat:").toLongOrNull()
                        if (id == null) {
                            route = "chats"
                        } else {
                            ChatScreen(
                                conversationId = id,
                                onBack = { route = "chats" },
                                onOpenLibrary = { route = "library" },
                            )
                        }
                    }
                    else -> ChatsScreen(
                        onOpenChat = { id -> route = "chat:$id" },
                        onOpenLibrary = { route = "library" },
                    )
                }
            }
        }
    }
}
