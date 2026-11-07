package dev.aether.chatapp.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.chat.MessageState
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.chat.conversationForEngine
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.ChatEvent
import dev.aether.chatapp.core.engine.EngineState
import dev.aether.chatapp.core.engine.LoadOpts
import dev.aether.chatapp.core.engine.Sampling
import dev.aether.chatapp.core.models.LocalModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatUiState(
    val models: List<LocalModel> = emptyList(),
    val selectedPath: String? = null,
    val backend: Backend = Backend.CPU,
    val cores: String = "2-7",
    val messages: List<UiMessage> = emptyList(),
    val streaming: Boolean = false,
    val notice: String? = null,
) {
    val selectedModel: LocalModel? get() = models.firstOrNull { it.file.path == selectedPath }
}

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AetherChatApp
    private val engine = app.container.engine
    private val modelRepository = app.container.models

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()
    val engineState: StateFlow<EngineState> = engine.state

    private var nextId = 1L
    private var chatJob: Job? = null
    private var turn = 0L

    init {
        viewModelScope.launch {
            modelRepository.models.collect { rows ->
                val models = rows.map { it.toLocalModel() }
                _state.update { current ->
                    val selected = current.selectedPath
                        ?.takeIf { path -> models.any { it.file.path == path } }
                        ?: models.firstOrNull()?.file?.path
                    current.copy(models = models, selectedPath = selected)
                }
            }
        }
        refreshModels()
    }

    fun refreshModels() {
        viewModelScope.launch { runCatching { modelRepository.refresh() } }
    }

    fun selectModel(path: String) {
        _state.update { if (it.streaming) it else it.copy(selectedPath = path) }
    }

    fun selectBackend(backend: Backend) {
        _state.update { if (it.streaming) it else it.copy(backend = backend) }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    fun newChat() {
        turn++
        if (_state.value.streaming) {
            engine.stop()
            chatJob?.cancel()
        }
        _state.update { it.copy(messages = emptyList(), streaming = false, notice = null) }
    }

    fun stop() = engine.stop()

    fun send(raw: String) {
        val text = raw.trim()
        val current = _state.value
        if (text.isEmpty() || current.streaming) return
        val model = current.selectedModel
        if (model == null) {
            _state.update {
                it.copy(notice = "No model. Push a .gguf into Android/data/dev.aether.chatapp/files/ and reopen the app.")
            }
            return
        }

        val user = UiMessage(nextId++, ChatRole.USER, text)
        val assistantId = nextId++
        val myTurn = ++turn
        engine.resetStop()
        _state.update {
            it.copy(
                messages = it.messages + user + UiMessage(
                    assistantId,
                    ChatRole.ASSISTANT,
                    "",
                    MessageState.STREAMING,
                    modelName = model.name,
                ),
                streaming = true,
                notice = null,
            )
        }

        chatJob = viewModelScope.launch {
            try {
                val loaded = engine.load(model, current.backend, LoadOpts(cores = current.cores))
                    .getOrElse { error ->
                        finishAssistant(assistantId, MessageState.ERROR, error.message ?: "Could not load the model")
                        _state.update { it.copy(notice = error.message ?: "Could not load the model") }
                        return@launch
                    }
                if (loaded.fallbackFrom != null) {
                    _state.update {
                        it.copy(
                            notice = "${loaded.fallbackFrom.label} could not load ${model.name}; running on CPU. " +
                                loaded.fallbackError.orEmpty(),
                        )
                    }
                }

                val history = conversationForEngine(_state.value.messages)
                engine.chat(history, Sampling()).collect { event ->
                    when (event) {
                        is ChatEvent.Text -> appendTo(assistantId, event.text)
                        is ChatEvent.Done -> {
                            val state = if (event.stats.finish == FinishReason.CANCELLED) {
                                MessageState.STOPPED
                            } else {
                                MessageState.COMPLETE
                            }
                            completeAssistant(assistantId, state, event.stats)
                        }
                        is ChatEvent.Failed -> {
                            finishAssistant(
                                assistantId,
                                MessageState.ERROR,
                                event.error.message ?: event.error.javaClass.simpleName,
                            )
                            _state.update { it.copy(notice = event.error.message ?: "Generation failed") }
                        }
                    }
                }
            } finally {
                if (turn == myTurn) _state.update { it.copy(streaming = false) }
            }
        }
    }

    private fun appendTo(id: Long, text: String) {
        _state.update { current ->
            current.copy(messages = current.messages.map { if (it.id == id) it.copy(content = it.content + text) else it })
        }
    }

    private fun completeAssistant(id: Long, state: MessageState, stats: ChatStats) {
        _state.update { current ->
            current.copy(
                messages = current.messages.map {
                    if (it.id == id) it.copy(state = state, stats = stats) else it
                },
            )
        }
    }

    private fun finishAssistant(id: Long, state: MessageState, text: String) {
        _state.update { current ->
            current.copy(
                messages = current.messages.map {
                    if (it.id != id) {
                        it
                    } else {
                        val content = if (it.content.isBlank()) text else it.content + "\n\n" + text
                        it.copy(content = content, state = state)
                    }
                },
            )
        }
    }

    override fun onCleared() {
        engine.stop()
        chatJob?.cancel()
        super.onCleared()
    }
}
