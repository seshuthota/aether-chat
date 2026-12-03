package dev.aether.chatapp.core.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** A finished talk (aether-chat-duplex.md 6.7). [endReason] is a `TalkEnd` name. */
@Entity(tableName = "talks")
data class TalkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long,
    val endReason: String,
    val frames: Int,
    val contextLength: Int,
    val filesVerified: Boolean,
    /** The two-sided WAV in filesDir/talks/, when recording was on. */
    val audioPath: String? = null,
)

/** One of the model's turns in a talk; a murmur has no text. */
@Entity(
    tableName = "talk_turns",
    foreignKeys = [
        ForeignKey(entity = TalkEntity::class, parentColumns = ["id"], childColumns = ["talkId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("talkId")],
)
data class TalkTurnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val talkId: Long,
    val turnIndex: Int,
    val startFrame: Int,
    val endFrame: Int?,
    val backchannel: Boolean,
    val byItself: Boolean,
    val text: String,
    val speechFrames: Int,
)

/** A talk in the history list: its first answer and how many answers and murmurs it had. */
data class TalkSummary(
    val id: Long,
    val startedAt: Long,
    val endedAt: Long,
    val endReason: String,
    val frames: Int,
    val audioPath: String?,
    val answers: Int,
    val murmurs: Int,
    val firstAnswer: String?,
)

@Dao
interface TalkDao {
    @Insert
    suspend fun insert(talk: TalkEntity): Long

    @Insert
    suspend fun insertTurns(turns: List<TalkTurnEntity>)

    @Transaction
    suspend fun insertWithTurns(talk: TalkEntity, turns: List<TalkTurnEntity>): Long {
        val id = insert(talk)
        insertTurns(turns.map { it.copy(talkId = id) })
        return id
    }

    @Query(
        """
        SELECT t.id, t.startedAt, t.endedAt, t.endReason, t.frames, t.audioPath,
            (SELECT COUNT(*) FROM talk_turns u WHERE u.talkId = t.id AND u.backchannel = 0) AS answers,
            (SELECT COUNT(*) FROM talk_turns u WHERE u.talkId = t.id AND u.backchannel = 1) AS murmurs,
            (SELECT u.text FROM talk_turns u WHERE u.talkId = t.id AND u.backchannel = 0 AND u.text != ''
                ORDER BY u.turnIndex LIMIT 1) AS firstAnswer
        FROM talks t ORDER BY t.startedAt DESC
        """,
    )
    fun summaries(): Flow<List<TalkSummary>>

    @Query("SELECT * FROM talks WHERE id = :id")
    suspend fun talk(id: Long): TalkEntity?

    @Query("SELECT * FROM talk_turns WHERE talkId = :id ORDER BY turnIndex")
    suspend fun turns(id: Long): List<TalkTurnEntity>

    @Query("DELETE FROM talks WHERE id = :id")
    suspend fun delete(id: Long)
}
