package dev.aether.chatapp.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.data.ConversationSummary
import dev.aether.chatapp.core.data.ModelEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatsUiState(
    val summaries: List<ConversationSummary> = emptyList(),
    val models: List<ModelEntity> = emptyList(),
    val notice: String? = null,
)

class ChatsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as AetherChatApp).container
    private val _state = MutableStateFlow(ChatsUiState())
    private var creating = false
    val state: StateFlow<ChatsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.conversations.observeSummaries().collect { summaries ->
                _state.update { it.copy(summaries = summaries) }
            }
        }
        viewModelScope.launch {
            container.models.models.collect { models ->
                _state.update { it.copy(models = models) }
            }
        }
    }

    /**
     * Opens a fresh chat: the newest conversation when it has no messages yet
     * (so New chat does not pile up empty ones), else a new conversation with
     * the most recently used model. Without a model nothing is created and
     * [onCreated] is not called; the welcome screen asks for one.
     */
    fun create(onCreated: (Long) -> Unit) {
        val empty = _state.value.summaries.maxByOrNull { it.updatedAt }?.takeIf { it.lastMessage == null }
        if (empty != null) {
            onCreated(empty.id)
            return
        }
        val model = _state.value.models.maxByOrNull { it.lastUsedAt ?: 0L }
            ?: _state.value.models.firstOrNull()
        if (model == null) {
            _state.update { it.copy(notice = "Download a model first from the library.") }
            return
        }
        if (creating) return
        creating = true
        viewModelScope.launch {
            try {
                val settings = container.conversations.settingsFor(model)
                val id = container.conversations.create(model, settings.systemPrompt)
                _state.update { it.copy(notice = null) }
                onCreated(id)
            } finally {
                creating = false
            }
        }
    }

    /** Opens a new chat with [modelId], as from the library's "Chat with it". */
    fun createWith(modelId: String, onCreated: (Long) -> Unit) {
        val model = _state.value.models.firstOrNull { it.id == modelId } ?: return
        if (creating) return
        creating = true
        viewModelScope.launch {
            try {
                val settings = container.conversations.settingsFor(model)
                onCreated(container.conversations.create(model, settings.systemPrompt))
            } finally {
                creating = false
            }
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            runCatching { container.conversations.deleteConversation(id) }
                .onFailure { error -> _state.update { it.copy(notice = error.message ?: "Could not delete the chat.") } }
        }
    }

    fun rename(id: Long, title: String) {
        viewModelScope.launch {
            runCatching { container.conversations.rename(id, title) }
        }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }
}
