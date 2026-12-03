package dev.aether.chatapp.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.data.ChatSearchHit
import dev.aether.chatapp.core.data.ConversationSummary
import dev.aether.chatapp.core.data.ModelEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatsUiState(
    val summaries: List<ConversationSummary> = emptyList(),
    val models: List<ModelEntity> = emptyList(),
    val notice: String? = null,
    /** The drawer's search box. */
    val query: String = "",
    /** Search results for [query]; null while the query is blank. */
    val hits: List<ChatSearchHit>? = null,
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class ChatsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as AetherChatApp).container
    private val _state = MutableStateFlow(ChatsUiState())
    private var creating = false
    val state: StateFlow<ChatsUiState> = _state.asStateFlow()

    init {
        val summaries = container.conversations.observeSummaries()
        viewModelScope.launch {
            summaries.collect { list ->
                _state.update { it.copy(summaries = list) }
            }
        }
        // Search again when the query settles or a chat changes (a reply
        // lands, a chat is deleted), so the results stay current.
        viewModelScope.launch {
            val query = _state.map { it.query.trim() }.distinctUntilChanged()
                .debounce { if (it.isEmpty()) 0L else 200L }
            combine(query, summaries) { q, _ -> q }
                .mapLatest { q -> if (q.isEmpty()) null else container.conversations.search(q) }
                .collect { hits -> _state.update { it.copy(hits = hits) } }
        }
        viewModelScope.launch {
            container.models.models.collect { models ->
                _state.update { it.copy(models = models) }
            }
        }
    }

    /**
     * Opens a fresh chat: the newest conversation when it has no messages yet
     * (so New chat does not pile up empty ones), else a new conversation, both
     * with the newest model ([modelForNewChat]). Without a model nothing is
     * created and [onCreated] is not called; the welcome screen asks for one.
     */
    fun create(onCreated: (Long) -> Unit) {
        val model = modelForNewChat(_state.value.models)
        val empty = _state.value.summaries.maxByOrNull { it.updatedAt }?.takeIf { it.lastMessage == null }
        if (empty != null) {
            if (model != null && switchEmptyChat(empty, model)) {
                viewModelScope.launch {
                    container.conversations.setModel(empty.id, model)
                    onCreated(empty.id)
                }
            } else {
                onCreated(empty.id)
            }
            return
        }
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
            runCatching {
                container.conversations.deleteConversation(id)
                container.attachments.removeConversation(id)
            }
                .onFailure { error -> _state.update { it.copy(notice = error.message ?: "Could not delete the chat.") } }
        }
    }

    fun rename(id: Long, title: String) {
        viewModelScope.launch {
            runCatching { container.conversations.rename(id, title) }
        }
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }
}

/**
 * The model a new chat starts with: the one added or used most recently, so
 * a model just downloaded wins over the one used last.
 */
internal fun modelForNewChat(models: List<ModelEntity>): ModelEntity? =
    models.maxByOrNull { maxOf(it.lastUsedAt ?: 0L, it.addedAt) }

/**
 * An empty chat that is reused takes [newest] when that model arrived or was
 * used after the chat was last changed; a model the user picked in it stays.
 */
internal fun switchEmptyChat(empty: ConversationSummary, newest: ModelEntity): Boolean =
    empty.modelId != newest.id && maxOf(newest.lastUsedAt ?: 0L, newest.addedAt) > empty.updatedAt
