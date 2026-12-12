package dev.aether.chatapp.core.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.aether.chatapp.core.engine.Backend
import dev.aether.chatapp.core.models.LocalModel
import java.io.File
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "models", indices = [Index(value = ["path"], unique = true)])
data class ModelEntity(
    @PrimaryKey val id: String,
    val name: String,
    val family: String,
    val architecture: String,
    val fileType: String,
    val path: String,
    val sizeBytes: Long,
    val sha256: String?,
    val source: String,
    val contextLength: Int,
    val backends: Int,
    val addedAt: Long,
    val lastUsedAt: Long? = null,
) {
    fun toLocalModel(): LocalModel = LocalModel(File(path), name)
    val backendSet: Set<Backend> get() = bitsToBackends(backends)
}

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val repo: String,
    val revision: String,
    val file: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String?,
    val bytesDone: Long,
    val state: String,
    val error: String?,
    val targetPath: String,
    val createdAt: Long,
)

object DownloadState {
    const val QUEUED = "queued"
    const val DOWNLOADING = "downloading"
    const val PAUSED = "paused"
    const val COMPLETE = "complete"
    const val FAILED = "failed"

    fun active(state: String): Boolean =
        state == QUEUED || state == DOWNLOADING || state == PAUSED || state == FAILED

    /**
     * Still on its way to the phone. Not COMPLETE: a removed model keeps its
     * finished row, and must be downloadable again.
     */
    fun inProgress(state: String): Boolean =
        state == QUEUED || state == DOWNLOADING || state == PAUSED
}

fun Set<Backend>.toBits(): Int = fold(0) { bits, backend ->
    bits or when (backend) {
        Backend.CPU -> 1
        Backend.GPU -> 2
        Backend.DSP -> 4
    }
}

fun bitsToBackends(bits: Int): Set<Backend> = buildSet {
    if (bits and 1 != 0) add(Backend.CPU)
    if (bits and 2 != 0) add(Backend.GPU)
    if (bits and 4 != 0) add(Backend.DSP)
}

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY COALESCE(lastUsedAt, addedAt) DESC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE path = :path LIMIT 1")
    suspend fun byPath(path: String): ModelEntity?

    @Query("SELECT * FROM models WHERE id = :id")
    suspend fun byId(id: String): ModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(model: ModelEntity)

    @Query("DELETE FROM models WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE models SET lastUsedAt = :time WHERE id = :id")
    suspend fun touch(id: String, time: Long)

    @Query("UPDATE models SET backends = :bits WHERE id = :id")
    suspend fun setBackends(id: String, bits: Int)
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun byId(id: String): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(download: DownloadEntity)

    @Query("UPDATE downloads SET bytesDone = :bytes, state = :state, error = :error WHERE id = :id")
    suspend fun update(id: String, bytes: Long, state: String, error: String?)

    @Query("UPDATE downloads SET bytesDone = :bytes WHERE id = :id")
    suspend fun updateBytes(id: String, bytes: Long)

    @Query("SELECT * FROM downloads WHERE targetPath = :path ORDER BY createdAt DESC LIMIT 1")
    suspend fun byTarget(path: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE state = :state")
    suspend fun inState(state: String): List<DownloadEntity>

    @Query("UPDATE downloads SET bytesDone = :bytes WHERE id = :id AND state = :state")
    suspend fun updateBytesWhenIn(id: String, bytes: Long, state: String)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: String)
}

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val modelId: String?,
    val modelName: String?,
    val systemPrompt: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val trimmed: Boolean = false,
)

/** A chat row with its latest message for the Chats list. */
data class ConversationSummary(
    val id: Long,
    val title: String,
    val modelId: String?,
    val modelName: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val lastMessage: String?,
)

/** A chat found by a search; [matchText] is the latest message that matched, null for a title match only. */
data class ChatSearchHit(
    val id: Long,
    val title: String,
    val modelName: String?,
    val updatedAt: Long,
    val matchText: String?,
)

@Entity(tableName = "messages", indices = [Index("conversationId")])
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val position: Int,
    val role: String,
    val content: String,
    val state: String,
    val finish: String? = null,
    val prefillTokens: Int? = null,
    val reusedTokens: Int? = null,
    val prefillMs: Double? = null,
    val decodeTokens: Int? = null,
    val decodeMs: Double? = null,
    val backend: String? = null,
    val modelName: String? = null,
    val createdAt: Long,
    // A mixture-of-experts model's cache during this reply (ExpertStats).
    val expertCacheMb: Int? = null,
    val expertHits: Long? = null,
    val expertMisses: Long? = null,
    val expertBytesRead: Long? = null,
    val expertWaitMs: Double? = null,
    /** The reasoning before the reply, and how long it took. Never part of [content]. */
    val thinking: String? = null,
    val thinkingMs: Long? = null,
)

@Entity(tableName = "model_settings")
data class ModelSettingsEntity(
    @PrimaryKey val modelId: String,
    val backend: String,
    val cores: String,
    val contextLength: Int,
    val systemPrompt: String?,
    val temperature: Float,
    val topP: Float,
    val maxTokens: Int,
    val thinking: Int,
    val lookup: Int,
    val useFamilyDefaults: Boolean,
    val fixedSeed: Long? = null,
    /** A mixture-of-experts model's cache in MB; null decides from the free memory. */
    val expertCacheMb: Int? = null,
)

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query(
        """
        SELECT c.id, c.title, c.modelId, c.modelName, c.createdAt, c.updatedAt,
               (SELECT m.content FROM messages m WHERE m.conversationId = c.id
                ORDER BY m.position DESC LIMIT 1) AS lastMessage
        FROM conversations c ORDER BY c.updatedAt DESC
        """,
    )
    fun observeSummaries(): Flow<List<ConversationSummary>>

    /**
     * Chats whose title or any message matches [pattern] (a LIKE pattern
     * with `\` as the escape, see [likePattern]), newest first, with the
     * latest matching message. LIKE ignores case for ASCII letters only.
     */
    @Query(
        """
        SELECT c.id, c.title, c.modelName, c.updatedAt,
               (SELECT m.content FROM messages m
                WHERE m.conversationId = c.id AND m.content LIKE :pattern ESCAPE '\'
                ORDER BY m.position DESC LIMIT 1) AS matchText
        FROM conversations c
        WHERE c.title LIKE :pattern ESCAPE '\'
           OR EXISTS (SELECT 1 FROM messages m
                      WHERE m.conversationId = c.id AND m.content LIKE :pattern ESCAPE '\')
        ORDER BY c.updatedAt DESC
        LIMIT 100
        """,
    )
    suspend fun search(pattern: String): List<ChatSearchHit>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun byId(id: Long): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observe(id: Long): Flow<ConversationEntity?>

    @Insert
    suspend fun insert(conversation: ConversationEntity): Long

    @Query("UPDATE conversations SET title = :title, updatedAt = :time WHERE id = :id")
    suspend fun setTitle(id: Long, title: String, time: Long)

    @Query("UPDATE conversations SET modelId = :modelId, modelName = :modelName, updatedAt = :time WHERE id = :id")
    suspend fun setModel(id: Long, modelId: String?, modelName: String?, time: Long)

    @Query("UPDATE conversations SET systemPrompt = :prompt, updatedAt = :time WHERE id = :id")
    suspend fun setSystemPrompt(id: Long, prompt: String?, time: Long)

    @Query("UPDATE conversations SET trimmed = :trimmed WHERE id = :id")
    suspend fun setTrimmed(id: Long, trimmed: Boolean)

    @Query("UPDATE conversations SET updatedAt = :time WHERE id = :id")
    suspend fun touch(id: Long, time: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY position")
    fun observe(id: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY position")
    suspend fun list(id: Long): List<MessageEntity>

    @Query("SELECT COALESCE(MAX(position), -1) FROM messages WHERE conversationId = :id")
    suspend fun maxPosition(id: Long): Int

    @Insert
    suspend fun insert(message: MessageEntity): Long

    @Query("UPDATE messages SET content = :content WHERE id = :id")
    suspend fun updateContent(id: Long, content: String)

    @Query("UPDATE messages SET thinking = :thinking, thinkingMs = :thinkingMs WHERE id = :id")
    suspend fun updateThinking(id: Long, thinking: String, thinkingMs: Long?)

    @Query(
        """
        UPDATE messages SET content = :content, state = :state, finish = :finish,
            prefillTokens = :prefillTokens, reusedTokens = :reusedTokens, prefillMs = :prefillMs,
            decodeTokens = :decodeTokens, decodeMs = :decodeMs, backend = :backend,
            expertCacheMb = :expertCacheMb, expertHits = :expertHits, expertMisses = :expertMisses,
            expertBytesRead = :expertBytesRead, expertWaitMs = :expertWaitMs
        WHERE id = :id
        """,
    )
    suspend fun finish(
        id: Long,
        content: String,
        state: String,
        finish: String?,
        prefillTokens: Int?,
        reusedTokens: Int?,
        prefillMs: Double?,
        decodeTokens: Int?,
        decodeMs: Double?,
        backend: String?,
        expertCacheMb: Int?,
        expertHits: Long?,
        expertMisses: Long?,
        expertBytesRead: Long?,
        expertWaitMs: Double?,
    )

    @Query("UPDATE messages SET state = 'STOPPED' WHERE conversationId = :id AND state = 'STREAMING'")
    suspend fun markStreamingStopped(id: Long)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM messages WHERE conversationId = :id AND position >= :position")
    suspend fun deleteFrom(id: Long, position: Int)

    @Query("DELETE FROM messages WHERE conversationId = :id")
    suspend fun deleteAll(id: Long)

    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY position DESC LIMIT 1")
    suspend fun last(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE conversationId = :id AND role = 'USER' ORDER BY position DESC LIMIT 1")
    suspend fun lastUser(id: Long): MessageEntity?
}

@Dao
interface ModelSettingsDao {
    @Query("SELECT * FROM model_settings WHERE modelId = :id")
    suspend fun byId(id: String): ModelSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(settings: ModelSettingsEntity)

    @Query("DELETE FROM model_settings WHERE modelId = :id")
    suspend fun delete(id: String)
}

@Database(
    entities = [
        ModelEntity::class, DownloadEntity::class, ConversationEntity::class, MessageEntity::class, ModelSettingsEntity::class,
        TalkEntity::class, TalkTurnEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun models(): ModelDao
    abstract fun downloads(): DownloadDao
    abstract fun conversations(): ConversationDao
    abstract fun messages(): MessageDao
    abstract fun settings(): ModelSettingsDao
    abstract fun talks(): TalkDao
}

/** The M3 tables; model and download tables are unchanged from version 1. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `conversations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`title` TEXT NOT NULL, `modelId` TEXT, `modelName` TEXT, `systemPrompt` TEXT, " +
                "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `trimmed` INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`conversationId` INTEGER NOT NULL, `position` INTEGER NOT NULL, `role` TEXT NOT NULL, " +
                "`content` TEXT NOT NULL, `state` TEXT NOT NULL, `finish` TEXT, `prefillTokens` INTEGER, " +
                "`reusedTokens` INTEGER, `prefillMs` REAL, `decodeTokens` INTEGER, `decodeMs` REAL, " +
                "`backend` TEXT, `modelName` TEXT, `createdAt` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_conversationId` ON `messages` (`conversationId`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `model_settings` (`modelId` TEXT PRIMARY KEY NOT NULL, " +
                "`backend` TEXT NOT NULL, `cores` TEXT NOT NULL, `contextLength` INTEGER NOT NULL, " +
                "`systemPrompt` TEXT, `temperature` REAL NOT NULL, `topP` REAL NOT NULL, " +
                "`maxTokens` INTEGER NOT NULL, `thinking` INTEGER NOT NULL, `lookup` INTEGER NOT NULL, " +
                "`useFamilyDefaults` INTEGER NOT NULL, `fixedSeed` INTEGER)",
        )
    }
}

/**
 * No schema change: settings still on the app's old untouched defaults
 * (temperature 0.7, top-p 0.9, which every family but LFM3 got) follow the
 * family's recommended sampling from now on (FamilySampling.kt).
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "UPDATE model_settings SET useFamilyDefaults = 1 " +
                "WHERE useFamilyDefaults = 0 AND ABS(temperature - 0.7) < 0.0001 AND ABS(topP - 0.9) < 0.0001",
        )
    }
}

/** Talk's history (M6, aether-chat-duplex.md 6.7): the talks and their turns. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        TALK_TABLES_SQL.forEach(db::execSQL)
    }
}

/** Mixture-of-experts models (docs/moe.md): the cache setting, and what the cache did for a reply. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE model_settings ADD COLUMN expertCacheMb INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN expertCacheMb INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN expertHits INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN expertMisses INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN expertBytesRead INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN expertWaitMs REAL")
    }
}

/** A reply's reasoning, kept beside it. */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN thinking TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN thinkingMs INTEGER")
    }
}

/** As Room's exported schema 4 creates them (schemas/.../4.json), so the migration validates. */
internal val TALK_TABLES_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `talks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startedAt` INTEGER NOT NULL, " +
        "`endedAt` INTEGER NOT NULL, `endReason` TEXT NOT NULL, `frames` INTEGER NOT NULL, `contextLength` INTEGER NOT NULL, " +
        "`filesVerified` INTEGER NOT NULL, `audioPath` TEXT)",
    "CREATE TABLE IF NOT EXISTS `talk_turns` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `talkId` INTEGER NOT NULL, " +
        "`turnIndex` INTEGER NOT NULL, `startFrame` INTEGER NOT NULL, `endFrame` INTEGER, `backchannel` INTEGER NOT NULL, " +
        "`byItself` INTEGER NOT NULL, `text` TEXT NOT NULL, `speechFrames` INTEGER NOT NULL, " +
        "FOREIGN KEY(`talkId`) REFERENCES `talks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_talk_turns_talkId` ON `talk_turns` (`talkId`)",
)
