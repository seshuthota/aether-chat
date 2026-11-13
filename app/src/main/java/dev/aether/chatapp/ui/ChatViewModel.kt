package dev.aether.chatapp.ui

import android.app.ActivityManager
import android.app.Application
import android.os.Debug
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.core.chat.ChatMessage
import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.FamilySampling
import dev.aether.chatapp.core.chat.FamilySamplings
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.chat.MessageState
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.chat.conversationForEngine
import dev.aether.chatapp.core.chat.planContext
import dev.aether.chatapp.core.chat.replyBudget
import dev.aether.chatapp.core.chat.replyReserve
import dev.aether.chatapp.core.data.MessageEntity
import dev.aether.chatapp.core.data.ModelEntity
import dev.aether.chatapp.core.data.ModelSettingsEntity
import dev.aether.chatapp.core.data.toUi
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.engine.ChatEvent
import dev.aether.chatapp.core.engine.EngineState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import dev.aether.chatapp.core.engine.LiveReply
import dev.aether.chatapp.core.engine.LoadOpts
import dev.aether.chatapp.core.engine.Sampling
import dev.aether.chatapp.core.models.gguf.GgufReader
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BackendBenchmark(val backend: Backend, val loadMs: Long, val stats: ChatStats)

data class ChatUiState(
    val conversationId: Long,
    val title: String = "",
    val systemPrompt: String? = null,
    val model: ModelEntity? = null,
    val models: List<ModelEntity> = emptyList(),
    val settings: ModelSettingsEntity? = null,
    val messages: List<UiMessage> = emptyList(),
    val streaming: Boolean = false,
    val notice: String? = null,
    val trimmed: Boolean = false,
    val benchmark: List<BackendBenchmark>? = null,
    val benchmarkRunning: Boolean = false,
    val showStats: Boolean = true,
    /** Whether the stats panel is collapsed to one line. */
    val statsMinimized: Boolean = false,
    /** The app's memory (PSS, the mapped model's resident pages included), read when the engine settles. */
    val ramBytes: Long? = null,
    val totalRamBytes: Long = 0,
    /** The prompt's tokens (reused ones included) of the reply being written. */
    val livePromptTokens: Int? = null,
)

class ChatViewModel(
    application: Application,
    private val conversationId: Long,
) : AndroidViewModel(application) {
    private val container = (application as AetherChatApp).container
    private val engine = container.engine
    private val conversations = container.conversations
    private val models = container.models

    private val _state = MutableStateFlow(ChatUiState(conversationId))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()
    val engineState: StateFlow<EngineState> = engine.state
    val live: StateFlow<LiveReply?> = engine.live

    private var chatJob: Job? = null
    private var turn = 0L

    init {
        viewModelScope.launch {
            conversations.observeConversation(conversationId).collect { conversation ->
                if (conversation == null) return@collect
                val model = conversation.modelId?.let { models.byId(it) }
                val settings = model?.let { conversations.settingsFor(it) }
                _state.update {
                    it.copy(
                        title = conversation.title,
                        systemPrompt = conversation.systemPrompt,
                        model = model,
                        settings = settings,
                        trimmed = conversation.trimmed,
                    )
                }
            }
        }
        viewModelScope.launch {
            conversations.observeMessages(conversationId).collect { rows ->
                if (!_state.value.streaming) {
                    _state.update { it.copy(messages = rows.map(MessageEntity::toUi)) }
                }
            }
        }
        viewModelScope.launch {
            models.models.collect { rows -> _state.update { it.copy(models = rows) } }
        }
        viewModelScope.launch {
            container.appSettings.showStats.collect { show -> _state.update { it.copy(showStats = show) } }
        }
        viewModelScope.launch {
            container.appSettings.minimizeStats.collect { minimized ->
                _state.update { it.copy(statsMinimized = minimized) }
            }
        }
        viewModelScope.launch {
            val total = runCatching {
                ActivityManager.MemoryInfo().also { application.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
            }.getOrDefault(0L)
            _state.update { it.copy(totalRamBytes = total) }
            // After a load and after each reply: what the model now holds.
            engine.state.collectLatest { s ->
                when (s) {
                    is EngineState.Generating -> while (true) {
                        // The cache and activations grow as the reply does.
                        val pss = withContext(Dispatchers.Default) { processPssBytes() }
                        _state.update { it.copy(ramBytes = pss) }
                        delay(2_000)
                    }
                    is EngineState.Ready -> {
                        val pss = withContext(Dispatchers.Default) { processPssBytes() }
                        _state.update { it.copy(ramBytes = pss) }
                    }
                    EngineState.Idle, is EngineState.Failed -> _state.update { it.copy(ramBytes = null) }
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            conversations.markStreamingStopped(conversationId)
            _state.update {
                it.copy(messages = conversations.listMessages(conversationId).map(MessageEntity::toUi))
            }
        }
    }

    fun send(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || _state.value.streaming) return
        startTurn(clean, addUser = true)
    }

    fun stop() = engine.stop()

    fun regenerate(messageId: Long) {
        if (_state.value.streaming) return
        val message = _state.value.messages.firstOrNull { it.id == messageId } ?: return
        if (message.role != ChatRole.ASSISTANT) return
        viewModelScope.launch {
            conversations.deleteFrom(conversationId, message.position)
            val lastUser = conversations.lastUser(conversationId) ?: return@launch
            _state.update { current ->
                current.copy(messages = current.messages.filter { it.position < message.position })
            }
            startTurn(lastUser.content, addUser = false)
        }
    }

    fun editMessage(messageId: Long, newText: String) {
        if (_state.value.streaming) return
        val message = _state.value.messages.firstOrNull { it.id == messageId } ?: return
        if (message.role != ChatRole.USER) return
        val clean = newText.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            conversations.updateContent(messageId, clean)
            conversations.deleteFrom(conversationId, message.position + 1)
            _state.update { current ->
                current.copy(
                    messages = current.messages
                        .filter { it.position <= message.position }
                        .map { if (it.id == messageId) it.copy(content = clean) else it },
                )
            }
            startTurn(clean, addUser = false)
        }
    }

    fun deleteMessage(messageId: Long) {
        if (_state.value.streaming) return
        viewModelScope.launch {
            conversations.deleteMessage(messageId)
            _state.update { current -> current.copy(messages = current.messages.filterNot { it.id == messageId }) }
        }
    }

    fun selectModel(modelId: String) {
        if (_state.value.streaming) return
        val model = _state.value.models.firstOrNull { it.id == modelId } ?: return
        viewModelScope.launch {
            conversations.setModel(conversationId, model)
            val settings = conversations.settingsFor(model)
            _state.update { it.copy(model = model, settings = settings) }
            engine.unload()
        }
    }

    fun setBackend(backend: Backend) {
        val settings = _state.value.settings ?: return
        saveSettings(settings.copy(backend = backend.name), _state.value.systemPrompt)
    }

    fun saveSettings(settings: ModelSettingsEntity, systemPrompt: String?) {
        viewModelScope.launch {
            conversations.saveSettings(settings)
            conversations.setSystemPrompt(conversationId, systemPrompt)
            _state.update {
                it.copy(
                    settings = settings,
                    systemPrompt = systemPrompt?.takeIf { prompt -> prompt.isNotBlank() },
                    notice = "Settings saved.",
                )
            }
            engine.unload()
        }
    }

    fun setShowStats(show: Boolean) {
        viewModelScope.launch { runCatching { container.appSettings.setShowStats(show) } }
    }

    fun setStatsMinimized(minimized: Boolean) {
        viewModelScope.launch { runCatching { container.appSettings.setMinimizeStats(minimized) } }
    }

    private fun processPssBytes(): Long? = runCatching {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        info.totalPss * 1024L
    }.getOrNull()

    fun unloadModel() {
        viewModelScope.launch {
            engine.unload()
            _state.update { it.copy(notice = "Model unloaded.") }
        }
    }

    fun benchmark() {
        val current = _state.value
        if (current.streaming || current.benchmarkRunning) return
        val model = current.model ?: return
        val settings = current.settings ?: return
        viewModelScope.launch {
            _state.update { it.copy(benchmarkRunning = true, benchmark = null, notice = "Measuring backends…") }
            val results = mutableListOf<BackendBenchmark>()
            for (backend in Backend.entries) {
                try {
                    val loaded = engine.load(
                        model.toLocalModel(),
                        backend,
                        LoadOpts(cores = settings.cores, maxSeq = settings.contextLength),
                    )
                    if (loaded.isFailure) continue
                    engine.resetStop()
                    val events = engine.chat(
                        listOf(ChatMessage(ChatRole.USER, "Write one short sentence about the sea.")),
                        Sampling(temperature = 0.7f, topP = 0.9f, maxTokens = 64, seed = 1),
                    ).toList()
                    val stats = events.filterIsInstance<ChatEvent.Done>().lastOrNull()?.stats
                    if (stats != null) {
                        results += BackendBenchmark(backend, loaded.getOrThrow().info.loadMs, stats)
                    }
                } catch (e: Exception) {
                    // A backend that cannot run this model is simply absent.
                } finally {
                    engine.unload()
                }
            }
            _state.update {
                it.copy(
                    benchmarkRunning = false,
                    benchmark = results,
                    notice = if (results.isEmpty()) "No backend loaded the model." else "Benchmark done.",
                )
            }
        }
    }

    fun dismissBenchmark() {
        _state.update { it.copy(benchmark = null) }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    private fun startTurn(text: String, addUser: Boolean) {
        val current = _state.value
        val model = current.model
        val modelSettings = current.settings
        if (model == null || modelSettings == null) {
            _state.update { it.copy(notice = "Pick a model first.") }
            return
        }
        engine.resetStop()
        val myTurn = ++turn
        _state.update { it.copy(streaming = true, notice = null) }
        chatJob = viewModelScope.launch {
            var assistantId: Long? = null
            var assistantContent = ""
            var finished = false
            try {
                if (addUser) {
                    val user = conversations.append(
                        conversationId,
                        ChatRole.USER,
                        text,
                        MessageState.COMPLETE,
                        model.name,
                    )
                    conversations.titleIfNew(conversationId, text)
                    _state.update { it.copy(messages = it.messages + user.toUi()) }
                }
                val assistant = conversations.append(
                    conversationId,
                    ChatRole.ASSISTANT,
                    "",
                    MessageState.STREAMING,
                    model.name,
                )
                assistantId = assistant.id
                _state.update { it.copy(messages = it.messages + assistant.toUi()) }
                models.touch(model.path)

                val backend = Backend.entries.firstOrNull { it.name == modelSettings.backend } ?: Backend.CPU
                val loaded = engine.load(
                    model.toLocalModel(),
                    backend,
                    LoadOpts(cores = modelSettings.cores, maxSeq = modelSettings.contextLength),
                )
                if (loaded.isFailure) {
                    val message = loaded.exceptionOrNull()?.message ?: "Could not load the model."
                    conversations.finish(assistant.id, message, MessageState.ERROR, null, backend.name)
                    finished = true
                    _state.update { state ->
                        state.copy(
                            notice = message,
                            messages = replace(state.messages, assistant.id, message, MessageState.ERROR, null),
                        )
                    }
                    return@launch
                }

                val notices = mutableListOf<String>()
                // A base model has no chat template; say why its replies ramble.
                withContext(Dispatchers.IO) { GgufReader.baseModelNote(File(model.path)) }?.let { notices += it }
                val info = loaded.getOrThrow()
                val actualBackend = info.info.backend
                if (info.fallbackFrom != null) {
                    notices += "${info.fallbackFrom.label} could not load ${model.name}; running on CPU. " +
                        info.fallbackError.orEmpty()
                    models.clearBackend(model.id, info.fallbackFrom)
                    val cpuSettings = modelSettings.copy(backend = Backend.CPU.name)
                    conversations.saveSettings(cpuSettings)
                    _state.update { it.copy(settings = cpuSettings) }
                }

                val context = engine.contextLength() ?: modelSettings.contextLength
                val family = FamilySamplings.of(model.architecture, model.family)
                val sampling = modelSettings.toSampling(model, family, context)
                val reserve = replyReserve(modelSettings.maxTokens, modelSettings.thinking, family, context)
                val body = conversationForEngine(_state.value.messages)
                val plan = planContext(
                    systemPrompt = _state.value.systemPrompt,
                    messages = body,
                    contextTokens = context,
                    maxTokens = reserve,
                ) { engine.promptLength(it) ?: 0 }
                if (!plan.fits) {
                    val message = "The last message is too long for the model's context " +
                        "(${plan.promptTokens} + $reserve > $context)."
                    conversations.finish(assistant.id, message, MessageState.ERROR, null, actualBackend.name)
                    finished = true
                    _state.update { state ->
                        state.copy(
                            notice = message,
                            messages = replace(state.messages, assistant.id, message, MessageState.ERROR, null),
                        )
                    }
                    return@launch
                }
                if (plan.droppedPairs > 0) {
                    conversations.setTrimmed(conversationId, true)
                    notices += "Older messages are out of the model's memory."
                }
                if (notices.isNotEmpty()) {
                    _state.update {
                        it.copy(
                            notice = notices.joinToString(" ").trim(),
                            trimmed = plan.droppedPairs > 0 || it.trimmed,
                        )
                    }
                }

                var lastSave = 0L
                _state.update { it.copy(livePromptTokens = plan.promptTokens) }
                // The engine needs prompt + max_tokens to fit, so a fixed
                // budget is capped and an unlimited one takes what is left.
                val budget = minOf(sampling.maxTokens, context - plan.promptTokens).coerceAtLeast(1)
                engine.chat(plan.messages, sampling.copy(maxTokens = budget)).collect { event ->
                    when (event) {
                        is ChatEvent.Text -> {
                            assistantContent += event.text
                            _state.update { state ->
                                state.copy(
                                    messages = replace(
                                        state.messages,
                                        assistant.id,
                                        assistantContent,
                                        MessageState.STREAMING,
                                        null,
                                    ),
                                )
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastSave > 500) {
                                lastSave = now
                                conversations.updateContent(assistant.id, assistantContent)
                            }
                        }

                        is ChatEvent.Done -> {
                            if (assistantContent.isBlank() && event.stats.finish == FinishReason.LENGTH) {
                                _state.update {
                                    it.copy(
                                        notice = "The model spent its whole reply budget reasoning. " +
                                            "Raise the longest reply, or turn thinking off.",
                                    )
                                }
                            }
                            val messageState = if (event.stats.finish == FinishReason.CANCELLED) {
                                MessageState.STOPPED
                            } else {
                                MessageState.COMPLETE
                            }
                            conversations.finish(
                                assistant.id,
                                assistantContent,
                                messageState,
                                event.stats,
                                actualBackend.name,
                            )
                            finished = true
                            _state.update { state ->
                                state.copy(
                                    messages = replace(
                                        state.messages,
                                        assistant.id,
                                        assistantContent,
                                        messageState,
                                        event.stats,
                                        actualBackend.name,
                                    ),
                                    streaming = false,
                                )
                            }
                            conversations.touch(conversationId)
                        }

                        is ChatEvent.Failed -> {
                            val message = event.error.message ?: event.error.javaClass.simpleName
                            val content = assistantContent.ifBlank { message }
                            conversations.finish(
                                assistant.id,
                                content,
                                MessageState.ERROR,
                                null,
                                actualBackend.name,
                            )
                            finished = true
                            _state.update { state ->
                                state.copy(
                                    notice = message,
                                    messages = replace(
                                        state.messages,
                                        assistant.id,
                                        content,
                                        MessageState.ERROR,
                                        null,
                                    ),
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                val id = assistantId
                if (id != null) {
                    withContext(NonCancellable) {
                        conversations.finish(
                            id,
                            assistantContent.ifBlank { message },
                            MessageState.ERROR,
                            null,
                            null,
                        )
                    }
                }
                _state.update { it.copy(notice = message) }
            } finally {
                val id = assistantId
                if (!finished && id != null) {
                    withContext(NonCancellable) {
                        conversations.finish(id, assistantContent, MessageState.STOPPED, null, null)
                    }
                    _state.update { state ->
                        state.copy(
                            messages = replace(
                                state.messages,
                                id,
                                assistantContent,
                                MessageState.STOPPED,
                                null,
                            ),
                        )
                    }
                }
                if (turn == myTurn) _state.update { it.copy(streaming = false) }
            }
        }
    }

    private fun replace(
        messages: List<UiMessage>,
        id: Long,
        content: String,
        state: MessageState,
        stats: ChatStats?,
        backend: String? = null,
    ): List<UiMessage> = messages.map {
        if (it.id == id) it.copy(content = content, state = state, stats = stats, backend = backend) else it
    }

    /**
     * The engine's sampling for [model]: the family's recommended values
     * (FamilySampling.kt) unless the user set temperature and top-p, and a
     * reply budget that leaves room for hidden reasoning and never exceeds
     * the model's context. A call site with a measured prompt narrows
     * [Sampling.maxTokens] to the room that prompt leaves.
     */
    private fun ModelSettingsEntity.toSampling(
        model: ModelEntity,
        family: FamilySampling,
        contextTokens: Int,
    ): Sampling = Sampling(
        temperature = if (useFamilyDefaults) family.temperature else temperature,
        topP = if (useFamilyDefaults) family.topP else topP,
        topK = family.topK,
        minP = family.minP,
        repeatPenalty = family.repeatPenalty,
        repeatLastN = family.repeatLastN,
        maxTokens = replyBudget(maxTokens, thinking, family, contextTokens),
        seed = fixedSeed ?: 0L,
        lookup = lookup,
        hideThink = true,
        thinking = when (thinking) {
            -1 -> null
            0 -> false
            else -> true
        },
    )

    override fun onCleared() {
        // Only this chat's own reply: a reply started elsewhere (another
        // chat, or a test driving the engine) keeps going.
        if (chatJob?.isActive == true) engine.stop()
        chatJob?.cancel()
        super.onCleared()
    }
}
