package dev.aether.chatapp.ui

import android.app.ActivityManager
import android.app.Application
import android.net.Uri
import android.os.Debug
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.BuildConfig
import dev.aether.chatapp.core.agent.AgentTools
import dev.aether.chatapp.core.agent.AttachedFile
import dev.aether.chatapp.core.agent.ChangePreview
import dev.aether.chatapp.core.agent.FileChange
import dev.aether.chatapp.core.agent.FileResult
import dev.aether.chatapp.core.agent.MAX_TOOL_STEPS
import dev.aether.chatapp.core.agent.PendingFile
import dev.aether.chatapp.core.agent.TOOL_READ_FILE
import dev.aether.chatapp.core.agent.TOOL_RUN_CODE
import dev.aether.chatapp.core.agent.TOOL_WEB_SEARCH
import dev.aether.chatapp.core.agent.ToolCall
import dev.aether.chatapp.core.agent.ToolStep
import dev.aether.chatapp.core.agent.isToolResult
import dev.aether.chatapp.core.agent.callsFromReply
import dev.aether.chatapp.core.agent.looksLikeToolDraft
import dev.aether.chatapp.core.agent.messagesJson
import dev.aether.chatapp.core.agent.nativeToolInstructions
import dev.aether.chatapp.core.agent.storedCall
import dev.aether.chatapp.core.agent.toolsJson
import dev.aether.chatapp.core.agent.parseToolCall
import dev.aether.chatapp.core.agent.readAttachedText
import dev.aether.chatapp.core.agent.safeName
import dev.aether.chatapp.core.agent.toolInstructions
import dev.aether.chatapp.core.agent.toolResultMessage
import dev.aether.chatapp.core.agent.toolStatus
import dev.aether.chatapp.core.agent.toolStepsUsed
import dev.aether.chatapp.core.agent.fileTextInContext
import dev.aether.chatapp.core.agent.unifiedDiff
import dev.aether.chatapp.core.agent.uniqueName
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
import dev.aether.chatapp.core.chat.ThinkingSplitter
import dev.aether.chatapp.core.chat.promptOpensThinking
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
    /** Web search for the tool loop. Off until the user turns it on. */
    val webSearch: Boolean = false,
    /** List, read, write, edit and run code. Writes wait for [pendingChange]. */
    val agent: Boolean = false,
    /** A file change waiting for Accept or Reject. */
    val pendingChange: ChangePreview? = null,
    /** A search waiting for Allow or Deny, with its exact query. */
    val pendingSearch: String? = null,
    /** Files chosen for the next message, not saved yet. */
    val pendingFiles: List<PendingFile> = emptyList(),
    /** Files already attached to messages in this chat. */
    val attachments: List<AttachedFile> = emptyList(),
    /** Whether [model] is a mixture of experts (docs/moe.md): CPU only, with an expert cache. */
    val hasExperts: Boolean = false,
    /** The build carries a Tavily key, so search does not use public instances. */
    val tavily: Boolean = false,
)

class ChatViewModel(
    application: Application,
    private val conversationId: Long,
) : AndroidViewModel(application) {
    private val container = (application as AetherChatApp).container
    private val engine = container.engine
    private val conversations = container.conversations
    private val models = container.models

    private val _state = MutableStateFlow(
        ChatUiState(conversationId, tavily = BuildConfig.TAVILY_API_KEY.isNotBlank()),
    )
    val state: StateFlow<ChatUiState> = _state.asStateFlow()
    val engineState: StateFlow<EngineState> = engine.state
    val live: StateFlow<LiveReply?> = engine.live

    private var chatJob: Job? = null
    private var turn = 0L
    private val userStop = AtomicBoolean(false)
    private var decision: CompletableDeferred<Boolean>? = null

    init {
        viewModelScope.launch {
            conversations.observeConversation(conversationId).collect { conversation ->
                if (conversation == null) return@collect
                val model = conversation.modelId?.let { models.byId(it) }
                val settings = model?.let { conversations.settingsFor(it) }
                val hasExperts = model != null && hasExperts(model)
                _state.update {
                    it.copy(
                        title = conversation.title,
                        systemPrompt = conversation.systemPrompt,
                        model = model,
                        settings = settings,
                        trimmed = conversation.trimmed,
                        hasExperts = hasExperts,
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
            container.appSettings.allowWebSearch.collect { enabled ->
                _state.update { it.copy(webSearch = enabled) }
            }
        }
        viewModelScope.launch {
            container.appSettings.agent.collect { enabled ->
                _state.update { it.copy(agent = enabled) }
            }
        }
        viewModelScope.launch {
            val files = withContext(Dispatchers.IO) { container.attachments.list(conversationId) }
            _state.update { it.copy(attachments = files) }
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
                    EngineState.Idle, is EngineState.Failed, is EngineState.Reserved -> _state.update { it.copy(ramBytes = null) }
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
        if (_state.value.streaming) return
        if (clean.isEmpty() && _state.value.pendingFiles.isEmpty()) return
        startTurn(clean.ifEmpty { "Look at the attached files." }, addUser = true)
    }

    fun stop() {
        userStop.set(true)
        decision?.complete(false)
        // A blocking search would otherwise keep running until it answers.
        container.webSearch.cancel()
        engine.stop()
    }

    fun setWebSearch(enabled: Boolean) {
        viewModelScope.launch { runCatching { container.appSettings.setAllowWebSearch(enabled) } }
    }

    fun setAgent(enabled: Boolean) {
        viewModelScope.launch { runCatching { container.appSettings.setAgent(enabled) } }
    }

    fun acceptChange() {
        decision?.complete(true)
    }

    fun rejectChange() {
        decision?.complete(false)
    }

    fun allowSearch() {
        decision?.complete(true)
    }

    fun denySearch() {
        decision?.complete(false)
    }

    /** Copies a document the user picked into the next message. Text only, capped. */
    fun attach(uri: Uri) {
        if (_state.value.streaming) return
        if (_state.value.pendingFiles.size >= 4) {
            _state.update { it.copy(notice = "You can attach up to 4 files.") }
            return
        }
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { copyPickedFile(uri) }
            if (saved == null) {
                _state.update { it.copy(notice = "Could not read that file.") }
            } else {
                _state.update { it.copy(pendingFiles = it.pendingFiles + saved, notice = null) }
            }
        }
    }

    fun removePending(path: String) {
        val file = _state.value.pendingFiles.firstOrNull { it.path == path } ?: return
        _state.update { it.copy(pendingFiles = it.pendingFiles.filterNot { pending -> pending.path == path }) }
        viewModelScope.launch(Dispatchers.IO) { File(file.path).delete() }
    }

    fun regenerate(messageId: Long) {
        if (_state.value.streaming) return
        val message = _state.value.messages.firstOrNull { it.id == messageId } ?: return
        if (message.role != ChatRole.ASSISTANT) return
        viewModelScope.launch {
            val removed = _state.value.messages.filter { it.position >= message.position }
            conversations.deleteFrom(conversationId, message.position)
            removed.forEach { container.attachments.removeMessage(conversationId, it.id) }
            _state.update { it.copy(attachments = it.attachments.filterNot { file -> file.messageId in removed.map { row -> row.id } }) }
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
            val removed = _state.value.messages.filter { it.position > message.position }
            conversations.deleteFrom(conversationId, message.position + 1)
            removed.forEach { container.attachments.removeMessage(conversationId, it.id) }
            _state.update { current ->
                current.copy(
                    messages = current.messages
                        .filter { it.position <= message.position }
                        .map { if (it.id == messageId) it.copy(content = clean) else it },
                    attachments = current.attachments.filterNot { file -> file.messageId in removed.map { row -> row.id } },
                )
            }
            startTurn(clean, addUser = false)
        }
    }

    fun deleteMessage(messageId: Long) {
        if (_state.value.streaming) return
        viewModelScope.launch {
            conversations.deleteMessage(messageId)
            container.attachments.removeMessage(conversationId, messageId)
            _state.update { current ->
                current.copy(
                    messages = current.messages.filterNot { it.id == messageId },
                    attachments = current.attachments.filterNot { it.messageId == messageId },
                )
            }
        }
    }

    fun selectModel(modelId: String) {
        if (_state.value.streaming) return
        val model = _state.value.models.firstOrNull { it.id == modelId } ?: return
        viewModelScope.launch {
            conversations.setModel(conversationId, model)
            val settings = conversations.settingsFor(model)
            val hasExperts = hasExperts(model)
            _state.update { it.copy(model = model, settings = settings, hasExperts = hasExperts) }
            engine.unload()
        }
    }

    private suspend fun hasExperts(model: ModelEntity): Boolean =
        withContext(Dispatchers.IO) { container.experts.expertModel(File(model.path)) != null }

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
            for (backend in Backend.entries.filter { it in model.backendSet }) {
                try {
                    val loaded = engine.load(
                        model.toLocalModel(),
                        backend,
                        settings.loadOpts(),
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

    /** Copies the picked document into the cache, at most 256 KB. */
    private fun copyPickedFile(uri: Uri): PendingFile? {
        val resolver = getApplication<Application>().contentResolver
        val display = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment ?: "file"
        val taken = _state.value.pendingFiles.map { it.name }.toSet() + _state.value.attachments.map { it.name }
        val name = uniqueName(display, taken)
        val directory = File(getApplication<Application>().cacheDir, "agent-pending").apply { mkdirs() }
        val dest = File(directory, "${System.nanoTime()}-${safeName(name)}")
        val input = resolver.openInputStream(uri) ?: return null
        input.use { source ->
            dest.outputStream().use { out ->
                val buffer = ByteArray(8192)
                var total = 0
                while (total < MAX_ATTACHMENT_BYTES) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    val take = minOf(read, MAX_ATTACHMENT_BYTES - total)
                    out.write(buffer, 0, take)
                    total += take
                }
            }
        }
        if (dest.length() == 0L) {
            dest.delete()
            return null
        }
        return PendingFile(name, dest.absolutePath)
    }

    private fun startTurn(text: String, addUser: Boolean) {
        val current = _state.value
        val model = current.model
        val modelSettings = current.settings
        if (model == null || modelSettings == null) {
            _state.update { it.copy(notice = "Pick a model first.") }
            return
        }
        userStop.set(false)
        engine.resetStop()
        val myTurn = ++turn
        _state.update { it.copy(streaming = true, notice = null) }
        chatJob = viewModelScope.launch {
            var assistantId: Long? = null
            var assistantContent = ""
            var split = ThinkingSplitter(startsInside = false)
            var thinkingFrom = 0L
            var thinkingMs: Long? = null
            var finished = false

            /** Shows and, with [save], stores the reasoning so far. */
            suspend fun keepThinking(id: Long, save: Boolean) {
                val thinking = split.thinking
                if (thinking.isBlank()) return
                _state.update { state ->
                    state.copy(
                        messages = state.messages.map {
                            if (it.id == id) it.copy(thinking = thinking, thinkingMs = thinkingMs) else it
                        },
                    )
                }
                if (save) conversations.updateThinking(id, thinking, thinkingMs)
            }
            try {
                if (addUser) {
                    val user = conversations.append(
                        conversationId,
                        ChatRole.USER,
                        text,
                        MessageState.COMPLETE,
                        model.name,
                    )
                    val pending = _state.value.pendingFiles
                    val saved = withContext(Dispatchers.IO) {
                        pending.map { file -> container.attachments.import(conversationId, user.id, file) }
                    }
                    conversations.titleIfNew(conversationId, text)
                    _state.update {
                        it.copy(
                            messages = it.messages + user.toUi(),
                            pendingFiles = emptyList(),
                            attachments = it.attachments + saved,
                        )
                    }
                }
                models.touch(model.path)

                val backend = Backend.entries.firstOrNull { it.name == modelSettings.backend } ?: Backend.CPU
                val loaded = engine.load(
                    model.toLocalModel(),
                    backend,
                    modelSettings.loadOpts(),
                )
                if (loaded.isFailure) {
                    val message = loaded.exceptionOrNull()?.message ?: "Could not load the model."
                    val failed = conversations.append(conversationId, ChatRole.ASSISTANT, message, MessageState.ERROR, model.name)
                    finished = true
                    assistantId = null
                    _state.update { state ->
                        state.copy(notice = message, messages = state.messages + failed.toUi())
                    }
                    return@launch
                }

                val notices = mutableListOf<String>()
                // A base model has no chat template; say why its replies ramble.
                withContext(Dispatchers.IO) { GgufReader.baseModelNote(File(model.path)) }?.let { notices += it }
                val info = loaded.getOrThrow()
                val actualBackend = info.info.backend
                val experts = info.info.experts
                if (experts != null && !info.reused && !experts.fromPack) {
                    notices += "Reading experts from the model file until the expert pack is ready: replies are slower."
                    // Runs already after an import; after a refused pack this starts it again.
                    withContext(Dispatchers.IO) { container.experts.build(File(model.path), model.name) }
                }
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
                if (notices.isNotEmpty()) {
                    _state.update { it.copy(notice = notices.joinToString(" ").trim()) }
                }

                // A regenerated turn keeps the tool calls it already used:
                // tool results are ordinary user-role messages.
                var toolsUsed = toolStepsUsed(_state.value.messages)
                // A search after reading a file or running code could carry
                // that text off the phone, so it waits for the user. Text read
                // in an earlier turn is still in the model's context, so a
                // regenerate or a later message waits too.
                var dataWasRead = fileTextInContext(_state.value.messages)
                agent@ while (true) {
                    val assistant = conversations.append(
                        conversationId,
                        ChatRole.ASSISTANT,
                        "",
                        MessageState.STREAMING,
                        model.name,
                    )
                    assistantId = assistant.id
                    assistantContent = ""
                    split = ThinkingSplitter(
                        startsInside = promptOpensThinking(model.architecture, modelSettings.thinking),
                        mayThink = modelSettings.thinking != 0,
                    )
                    thinkingFrom = 0L
                    thinkingMs = null
                    finished = false
                    _state.update { it.copy(messages = it.messages + assistant.toUi()) }

                    val fileNames = _state.value.attachments.map { it.name }.distinct()
                    // A model whose template renders tools gets them through
                    // the engine's tool calling; the others the TOOL lines.
                    val toolList = if (info.info.tools) {
                        toolsJson(_state.value.agent, _state.value.webSearch, fileNames.isNotEmpty())
                    } else {
                        null
                    }
                    val system = listOfNotNull(
                        _state.value.systemPrompt?.takeIf { it.isNotBlank() },
                        if (toolList != null) {
                            nativeToolInstructions(fileNames)
                        } else {
                            toolInstructions(_state.value.agent, _state.value.webSearch, fileNames)
                        },
                    ).joinToString("\n\n").ifBlank { null }
                    val toolTokens = toolList?.let { engine.toolsLength(it) } ?: 0
                    val plan = planContext(
                        systemPrompt = system,
                        messages = conversationForEngine(_state.value.messages),
                        contextTokens = context,
                        maxTokens = reserve,
                    ) { (engine.promptLength(it) ?: 0) + toolTokens }
                    if (!plan.fits) {
                        val message = "This message does not fit the model's context: it takes " +
                            "${plan.promptTokens} tokens, and a reply needs at least $reserve of the $context. " +
                            "Shorten it, or raise the context length in the chat settings."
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
                        _state.update { it.copy(trimmed = true, notice = "Older messages are out of the model's memory.") }
                    }

                    var lastSave = 0L
                    _state.update { it.copy(livePromptTokens = plan.promptTokens) }
                    val budget = minOf(sampling.maxTokens, context - plan.promptTokens).coerceAtLeast(1)
                    var cancelled = false
                    var failed = false
                    var nativeCalls = emptyList<ToolCall>()
                    val events = if (toolList != null) {
                        engine.chatTools(messagesJson(plan.messages), toolList, sampling.copy(maxTokens = budget))
                    } else {
                        engine.chat(plan.messages, sampling.copy(maxTokens = budget))
                    }
                    events.collect { event ->
                        when (event) {
                            is ChatEvent.Text -> {
                                val now = System.currentTimeMillis()
                                split.feed(event.text)
                                assistantContent = split.answer
                                if (thinkingFrom == 0L && split.thinking.isNotBlank()) thinkingFrom = now
                                if (thinkingFrom != 0L && thinkingMs == null) {
                                    val over = !split.inside
                                    if (over) thinkingMs = now - thinkingFrom
                                    val due = over || now - lastSave > THINKING_SAVE_MS
                                    if (due) lastSave = now
                                    keepThinking(assistant.id, save = due)
                                }
                                // The engine keeps call markup out of the text; only TOOL lines need hiding.
                                val shown = if (toolList == null && looksLikeToolDraft(assistantContent)) "" else assistantContent
                                _state.update { state ->
                                    state.copy(
                                        messages = replace(
                                            state.messages,
                                            assistant.id,
                                            shown,
                                            MessageState.STREAMING,
                                            null,
                                        ),
                                    )
                                }
                                if (now - lastSave > 500 && shown.isNotEmpty()) {
                                    lastSave = now
                                    conversations.updateContent(assistant.id, assistantContent)
                                }
                            }

                            is ChatEvent.Done -> {
                                split.finish(
                                    ended = event.toolReply == null &&
                                        (event.stats.finish == FinishReason.END_OF_TURN || event.stats.finish == FinishReason.STOP),
                                )
                                assistantContent = split.answer
                                if (thinkingFrom != 0L) {
                                    thinkingMs = thinkingMs ?: (System.currentTimeMillis() - thinkingFrom)
                                    conversations.updateThinking(assistant.id, split.thinking, thinkingMs)
                                    _state.update { state ->
                                        state.copy(
                                            messages = state.messages.map {
                                                if (it.id == assistant.id) it.copy(thinking = split.thinking, thinkingMs = thinkingMs) else it
                                            },
                                        )
                                    }
                                }
                                event.toolReply?.let { reply ->
                                    val read = callsFromReply(reply)
                                    nativeCalls = read.calls
                                    // The call is saved as the message, as a TOOL line was;
                                    // text before it is dropped, as before.
                                    assistantContent = read.calls.firstOrNull()?.let(::storedCall)
                                        ?: assistantContent.ifBlank { "The model tried to use a tool, but its call could not be read." }
                                }
                                if (assistantContent.isBlank() && event.stats.finish == FinishReason.LENGTH) {
                                    _state.update {
                                        it.copy(
                                            notice = "The model used the whole reply length on thinking and did not get to an answer. " +
                                                "Turn thinking off for this kind of question, or raise the longest reply.",
                                        )
                                    }
                                }
                                cancelled = event.stats.finish == FinishReason.CANCELLED
                                val messageState = if (cancelled) MessageState.STOPPED else MessageState.COMPLETE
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
                                    )
                                }
                                conversations.touch(conversationId)
                            }

                            is ChatEvent.Failed -> {
                                val message = event.error.message ?: event.error.javaClass.simpleName
                                if (thinkingFrom != 0L) {
                                    thinkingMs = thinkingMs ?: (System.currentTimeMillis() - thinkingFrom)
                                    keepThinking(assistant.id, save = true)
                                }
                                val content = assistantContent.ifBlank { message }
                                conversations.finish(assistant.id, content, MessageState.ERROR, null, actualBackend.name)
                                finished = true
                                failed = true
                                _state.update { state ->
                                    state.copy(
                                        notice = message,
                                        messages = replace(state.messages, assistant.id, content, MessageState.ERROR, null),
                                    )
                                }
                            }
                        }
                    }
                    if (failed || cancelled || userStop.get()) break
                    val calls = if (toolList != null) nativeCalls else listOfNotNull(parseToolCall(assistantContent))
                    if (calls.isEmpty()) break
                    // Several calls in one reply run in order; each after the
                    // first gets its own message, so every call sits right
                    // before its result.
                    for ((index, call) in calls.withIndex()) {
                        var callId = assistant.id
                        if (index > 0) {
                            val next = conversations.append(
                                conversationId,
                                ChatRole.ASSISTANT,
                                storedCall(call),
                                MessageState.COMPLETE,
                                model.name,
                            )
                            callId = next.id
                            _state.update { it.copy(messages = it.messages + next.toUi()) }
                        }
                        if (toolsUsed >= MAX_TOOL_STEPS) {
                            // Keep the note as the message: leaving the TOOL line
                            // last would draw it as a tool status and hide this.
                            val note = "Stopped after $MAX_TOOL_STEPS tool calls. Ask to continue."
                            conversations.updateContent(callId, note)
                            _state.update { state ->
                                state.copy(
                                    notice = note,
                                    messages = replace(state.messages, callId, note, MessageState.COMPLETE, null, actualBackend.name),
                                )
                            }
                            break@agent
                        }
                        toolsUsed++
                        _state.update { it.copy(notice = toolStatus(call)) }
                        val tools = agentTools()
                        val step = if (call.tool == TOOL_WEB_SEARCH && dataWasRead) {
                            _state.update {
                                it.copy(
                                    pendingSearch = call.query.orEmpty(),
                                    notice = "Allow this search? The query leaves the phone.",
                                )
                            }
                            val allowed = awaitDecision()
                            _state.update { it.copy(pendingSearch = null) }
                            when {
                                userStop.get() -> null
                                allowed -> tools.step(call)
                                else -> ToolStep.Done("The user denied the search. Do not send it.")
                            }
                        } else {
                            tools.step(call)
                        }
                        if (call.tool == TOOL_READ_FILE || call.tool == TOOL_RUN_CODE) dataWasRead = true
                        if (step == null) {
                            recordStoppedCall(call, null)
                            _state.update { it.copy(notice = null, pendingChange = null, pendingSearch = null) }
                            break@agent
                        }
                        val result = when (step) {
                            is ToolStep.Done -> step.text
                            is ToolStep.NeedsConfirm -> {
                                val preview = ChangePreview(
                                    step.change.name,
                                    unifiedDiff(step.change.before.orEmpty(), step.change.after),
                                    step.change.before == null,
                                )
                                _state.update { it.copy(pendingChange = preview, notice = "Accept or reject the change to ${step.change.name}.") }
                                val accepted = awaitDecision()
                                _state.update { it.copy(pendingChange = null) }
                                if (userStop.get()) null
                                else if (accepted) applyChange(step.change)
                                else "The user rejected the change."
                            }
                        }
                        if (result == null || userStop.get()) {
                            recordStoppedCall(call, result)
                            _state.update { it.copy(notice = null, pendingChange = null) }
                            break@agent
                        }
                        val toolMessage = conversations.append(
                            conversationId,
                            ChatRole.USER,
                            toolResultMessage(call, result),
                            MessageState.COMPLETE,
                            null,
                        )
                        _state.update { it.copy(messages = it.messages + toolMessage.toUi(), notice = null) }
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
                        if (thinkingFrom != 0L) {
                            thinkingMs = thinkingMs ?: (System.currentTimeMillis() - thinkingFrom)
                            keepThinking(id, save = true)
                        }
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
                if (turn == myTurn) {
                    _state.update { it.copy(streaming = false, pendingChange = null, pendingSearch = null) }
                }
            }
        }
    }

    /**
     * Closes a tool call the user stopped. Without a result after it, the
     * next turn would send the model a TOOL line that was never answered.
     */
    private suspend fun recordStoppedCall(call: ToolCall, result: String?) {
        val text = result ?: "The user stopped this before it ran."
        val message = withContext(NonCancellable) {
            conversations.append(conversationId, ChatRole.USER, toolResultMessage(call, text), MessageState.COMPLETE, null)
        }
        _state.update { it.copy(messages = it.messages + message.toUi()) }
    }

    private fun agentTools(): AgentTools = AgentTools(
        agent = _state.value.agent,
        webSearch = _state.value.webSearch,
        search = container.webSearch::search,
        openFile = { name -> openAttached(name) },
        listFiles = { container.attachments.list(conversationId).map { it.name }.distinct() },
        runCode = { code, files -> container.scripts.run(code, files) },
        fileText = {
            container.attachments.list(conversationId).distinctBy { it.name }.associate { file ->
                val text = container.attachments.find(conversationId, file.name)?.let { readAttachedText(it) }.orEmpty()
                file.name to text
            }
        },
    )

    private fun openAttached(name: String): FileResult {
        val file = container.attachments.find(conversationId, name)
        if (file == null) {
            val names = container.attachments.list(conversationId).map { it.name }.distinct()
            val which = if (names.isEmpty()) "No files are attached." else "Attached files: ${names.joinToString(", ")}."
            return FileResult.Missing("No attached file named \"$name\". $which")
        }
        return FileResult.Text(readAttachedText(file))
    }

    private suspend fun applyChange(change: FileChange): String {
        val anchor = _state.value.messages.lastOrNull { it.role == ChatRole.USER && !isToolResult(it.content) }?.id
            ?: return "There is no message to attach the file to."
        val saved = withContext(Dispatchers.IO) {
            container.attachments.putText(conversationId, anchor, change.name, change.after)
        }
        _state.update { state ->
            state.copy(attachments = state.attachments.filterNot { it.name == saved.name } + saved)
        }
        val verb = if (change.before == null) "Created" else "Updated"
        return "$verb ${change.name} (${change.after.length} characters)."
    }

    private suspend fun awaitDecision(): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        decision = deferred
        return try {
            deferred.await()
        } finally {
            if (decision === deferred) decision = null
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
     * reply budget that leaves room for reasoning and never exceeds
     * the model's context. A call site with a measured prompt narrows
     * [Sampling.maxTokens] to the room that prompt leaves. The reasoning comes
     * through (hideThink off): [ThinkingSplitter] parts it from the answer.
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
        hideThink = false,
        thinking = when (thinking) {
            -1 -> null
            0 -> false
            else -> true
        },
    )

    private fun ModelSettingsEntity.loadOpts() =
        LoadOpts(cores = cores, maxSeq = contextLength, expertCacheMb = expertCacheMb)

    private companion object {
        const val MAX_ATTACHMENT_BYTES = 256 * 1024

        /** How often reasoning in progress is stored. */
        const val THINKING_SAVE_MS = 2000
    }

    override fun onCleared() {
        // Only this chat's own reply: a reply started elsewhere (another
        // chat, or a test driving the engine) keeps going.
        if (chatJob?.isActive == true) engine.stop()
        chatJob?.cancel()
        super.onCleared()
    }
}
