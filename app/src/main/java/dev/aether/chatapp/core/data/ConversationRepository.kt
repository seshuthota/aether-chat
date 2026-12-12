package dev.aether.chatapp.core.data

import dev.aether.chatapp.core.chat.ChatRole
import dev.aether.chatapp.core.chat.ChatStats
import dev.aether.chatapp.core.chat.ExpertStats
import dev.aether.chatapp.core.chat.FamilySamplings
import dev.aether.chatapp.core.chat.FinishReason
import dev.aether.chatapp.core.chat.MessageState
import dev.aether.chatapp.core.chat.UiMessage
import dev.aether.chatapp.core.engine.Backend
import kotlinx.coroutines.flow.Flow

/** Conversations, their messages, and the per-model chat settings. */
class ConversationRepository(
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val settingsDao: ModelSettingsDao,
) {
    fun observeSummaries(): Flow<List<ConversationSummary>> = conversations.observeSummaries()
    fun observeConversation(id: Long): Flow<ConversationEntity?> = conversations.observe(id)
    fun observeMessages(id: Long): Flow<List<MessageEntity>> = messages.observe(id)

    /** Chats whose title or messages contain [query]; empty for a blank query. */
    suspend fun search(query: String): List<ChatSearchHit> =
        if (query.isBlank()) emptyList() else conversations.search(likePattern(query))

    suspend fun conversation(id: Long): ConversationEntity? = conversations.byId(id)
    suspend fun listMessages(id: Long): List<MessageEntity> = messages.list(id)

    suspend fun create(model: ModelEntity, systemPrompt: String? = null): Long {
        val now = System.currentTimeMillis()
        val id = conversations.insert(
            ConversationEntity(
                title = "New chat",
                modelId = model.id,
                modelName = model.name,
                systemPrompt = systemPrompt,
                createdAt = now,
                updatedAt = now,
            ),
        )
        settingsFor(model)
        return id
    }

    suspend fun markStreamingStopped(id: Long) = messages.markStreamingStopped(id)

    suspend fun append(
        conversationId: Long,
        role: ChatRole,
        content: String,
        state: MessageState,
        modelName: String?,
    ): MessageEntity {
        val entity = MessageEntity(
            conversationId = conversationId,
            position = messages.maxPosition(conversationId) + 1,
            role = role.name,
            content = content,
            state = state.name,
            modelName = modelName,
            createdAt = System.currentTimeMillis(),
        )
        val id = messages.insert(entity)
        conversations.touch(conversationId, System.currentTimeMillis())
        return entity.copy(id = id)
    }

    suspend fun updateContent(id: Long, content: String) = messages.updateContent(id, content)

    suspend fun updateThinking(id: Long, thinking: String, thinkingMs: Long?) =
        messages.updateThinking(id, thinking, thinkingMs)

    suspend fun finish(
        id: Long,
        content: String,
        state: MessageState,
        stats: ChatStats?,
        backend: String?,
    ) {
        messages.finish(
            id = id,
            content = content,
            state = state.name,
            finish = stats?.finish?.name,
            prefillTokens = stats?.prefillTokens,
            reusedTokens = stats?.reusedTokens,
            prefillMs = stats?.prefillMs,
            decodeTokens = stats?.decodeTokens,
            decodeMs = stats?.decodeMs,
            backend = backend,
            expertCacheMb = stats?.experts?.cacheMb,
            expertHits = stats?.experts?.hits,
            expertMisses = stats?.experts?.misses,
            expertBytesRead = stats?.experts?.bytesRead,
            expertWaitMs = stats?.experts?.waitMs,
        )
    }

    suspend fun deleteMessage(id: Long) = messages.delete(id)
    suspend fun deleteFrom(conversationId: Long, position: Int) = messages.deleteFrom(conversationId, position)
    suspend fun lastMessage(conversationId: Long): MessageEntity? = messages.last(conversationId)
    suspend fun lastUser(conversationId: Long): MessageEntity? = messages.lastUser(conversationId)

    suspend fun deleteConversation(id: Long) {
        messages.deleteAll(id)
        conversations.delete(id)
    }

    suspend fun rename(id: Long, title: String) {
        conversations.setTitle(id, title.ifBlank { "New chat" }.take(80), System.currentTimeMillis())
    }

    /** Gives a new conversation its title from the first user message. */
    suspend fun titleIfNew(id: Long, firstUserText: String) {
        val current = conversations.byId(id) ?: return
        if (current.title == "New chat" || current.title.isBlank()) {
            conversations.setTitle(id, firstUserText.trim().take(40).ifBlank { "New chat" }, System.currentTimeMillis())
        }
    }

    suspend fun setModel(id: Long, model: ModelEntity) {
        conversations.setModel(id, model.id, model.name, System.currentTimeMillis())
    }

    suspend fun setSystemPrompt(id: Long, prompt: String?) {
        conversations.setSystemPrompt(id, prompt?.takeIf { it.isNotBlank() }, System.currentTimeMillis())
    }

    suspend fun setTrimmed(id: Long, trimmed: Boolean) = conversations.setTrimmed(id, trimmed)
    suspend fun touch(id: Long) = conversations.touch(id, System.currentTimeMillis())

    suspend fun settingsFor(model: ModelEntity): ModelSettingsEntity =
        settingsDao.byId(model.id) ?: defaultSettings(model).also { settingsDao.upsert(it) }

    suspend fun saveSettings(settings: ModelSettingsEntity) = settingsDao.upsert(settings)

    fun defaultSettings(model: ModelEntity): ModelSettingsEntity = defaultModelSettings(model)

    companion object {
        const val MAX_CONTEXT = 4096
        const val DEFAULT_MAX_TOKENS = 512
    }
}

/**
 * The first settings for a model: CPU, a safe context, and the family's
 * thinking, reply length and recommended sampling (FamilySampling.kt), which [ModelSettingsEntity.useFamilyDefaults]
 * keeps following until the user sets temperature and top-p themselves.
 */
fun defaultModelSettings(model: ModelEntity): ModelSettingsEntity {
    val family = FamilySamplings.of(model.architecture, model.family)
    val context = model.contextLength.takeIf { it in 1..ConversationRepository.MAX_CONTEXT }
        ?: ConversationRepository.MAX_CONTEXT
    return ModelSettingsEntity(
        modelId = model.id,
        backend = Backend.CPU.name,
        cores = "2-7",
        contextLength = minOf(ConversationRepository.MAX_CONTEXT, context),
        systemPrompt = null,
        temperature = family.temperature,
        topP = family.topP,
        maxTokens = family.firstMaxTokens,
        thinking = family.firstThinking,
        lookup = 0,
        useFamilyDefaults = true,
        fixedSeed = null,
    )
}

fun MessageEntity.toUi(): UiMessage = UiMessage(
    id = id,
    role = ChatRole.valueOf(role),
    content = content,
    state = MessageState.valueOf(state),
    stats = if (prefillTokens != null || decodeTokens != null) {
        ChatStats(
            prefillTokens = prefillTokens ?: 0,
            prefillMs = prefillMs ?: 0.0,
            decodeTokens = decodeTokens ?: 0,
            decodeMs = decodeMs ?: 0.0,
            reusedTokens = reusedTokens ?: 0,
            replyTokens = decodeTokens ?: 0,
            finish = finish?.let { runCatching { FinishReason.valueOf(it) }.getOrNull() }
                ?: FinishReason.END_OF_TURN,
            experts = expertCacheMb?.let {
                ExpertStats(it, expertHits ?: 0, expertMisses ?: 0, expertBytesRead ?: 0, expertWaitMs ?: 0.0)
            },
        )
    } else {
        null
    },
    modelName = modelName,
    position = position,
    backend = backend,
    thinking = thinking.orEmpty(),
    thinkingMs = thinkingMs,
)
