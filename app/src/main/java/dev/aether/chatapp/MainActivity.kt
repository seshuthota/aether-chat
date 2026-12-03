package dev.aether.chatapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.ui.AboutDialog
import dev.aether.chatapp.ui.AetherChatTheme
import dev.aether.chatapp.ui.ChatActions
import dev.aether.chatapp.ui.ChatContent
import dev.aether.chatapp.ui.ChatScreen
import dev.aether.chatapp.ui.ChatUiState
import dev.aether.chatapp.ui.ChatsViewModel
import dev.aether.chatapp.ui.DrawerActions
import dev.aether.chatapp.ui.DrawerContent
import dev.aether.chatapp.ui.LibraryScreen
import dev.aether.chatapp.ui.TalkScreen
import kotlinx.coroutines.launch

/**
 * One chat at a time with the conversations in a drawer, as chat apps do.
 * The app opens on a fresh chat; the model library is the other screen.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AetherChatTheme {
                val chats: ChatsViewModel = viewModel()
                val chatsState by chats.state.collectAsStateWithLifecycle()
                var current by rememberSaveable { mutableStateOf<Long?>(null) }
                var library by rememberSaveable { mutableStateOf(false) }
                var talk by rememberSaveable { mutableStateOf(false) }
                var about by rememberSaveable { mutableStateOf(false) }
                val drawer = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()

                // With no chat open, open a fresh one as soon as there is a
                // model to chat with.
                LaunchedEffect(chatsState.models, current) {
                    if (current == null && chatsState.models.isNotEmpty()) chats.create { current = it }
                }

                fun newChat() {
                    scope.launch { drawer.close() }
                    chats.create { current = it }
                }

                if (talk) {
                    BackHandler { talk = false }
                    TalkScreen(onBack = { talk = false })
                } else if (library) {
                    BackHandler { library = false }
                    LibraryScreen(
                        onBack = { library = false },
                        onChatWith = { model ->
                            chats.createWith(model.id) {
                                current = it
                                library = false
                            }
                        },
                    )
                } else {
                    ModalNavigationDrawer(
                        drawerState = drawer,
                        drawerContent = {
                            ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                                DrawerContent(
                                    summaries = chatsState.summaries,
                                    currentId = current,
                                    modelCount = chatsState.models.size,
                                    query = chatsState.query,
                                    hits = chatsState.hits,
                                    actions = DrawerActions(
                                        onNewChat = ::newChat,
                                        onOpenChat = { id ->
                                            current = id
                                            // A chat opened from the results ends the search.
                                            chats.setQuery("")
                                            scope.launch { drawer.close() }
                                        },
                                        onQuery = chats::setQuery,
                                        onModels = {
                                            scope.launch { drawer.close() }
                                            library = true
                                        },
                                        onTalk = {
                                            scope.launch { drawer.close() }
                                            talk = true
                                        },
                                        onAbout = { about = true },
                                        onRename = chats::rename,
                                        onDelete = { id ->
                                            chats.delete(id)
                                            if (id == current) current = null
                                        },
                                    ),
                                )
                            }
                        },
                    ) {
                        if (drawer.isOpen) BackHandler { scope.launch { drawer.close() } }
                        val id = current
                        if (id != null) {
                            ChatScreen(
                                conversationId = id,
                                onOpenDrawer = { scope.launch { drawer.open() } },
                                onNewChat = ::newChat,
                                onOpenLibrary = { library = true },
                            )
                        } else {
                            // No model yet: the welcome, which leads to the library.
                            ChatContent(
                                state = ChatUiState(conversationId = 0, models = chatsState.models),
                                engineState = EngineState.Idle,
                                input = "",
                                actions = ChatActions(
                                    onOpenDrawer = { scope.launch { drawer.open() } },
                                    onGetModel = { library = true },
                                    onOpenModels = { library = true },
                                    onAbout = { about = true },
                                ),
                            )
                        }
                    }
                }
                if (about) AboutDialog { about = false }
            }
        }
    }
}
