package dev.aether.chatapp.core.duplex

import dev.aether.chatapp.core.data.TalkDao
import dev.aether.chatapp.core.data.TalkEntity
import dev.aether.chatapp.core.data.TalkSummary
import dev.aether.chatapp.core.data.TalkTurnEntity
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Past talks (6.7): every talk that ends is kept with its turns and, when
 * recording was on, its two-sided WAV in [audioDir] (`filesDir/talks/`).
 * Talks are listed on the Talk screen, not in Chats: a talk has no user
 * text and cannot be continued.
 */
class TalkHistory(
    private val dao: TalkDao,
    private val audioDir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    val summaries: Flow<List<TalkSummary>> get() = dao.summaries()

    suspend fun turns(id: Long): List<TalkTurnEntity> = dao.turns(id)

    suspend fun talk(id: Long): TalkEntity? = dao.talk(id)

    /** Keeps a finished talk; the WAV is written first, so a row never names a missing file. */
    suspend fun save(reason: TalkEnd, result: TalkResult): Long = withContext(io) {
        val audio = result.recording?.let { rec ->
            val file = File(audioDir, "talk-${result.startedAtMs}.wav")
            runCatching { rec.write(file) }.map { file.path }.getOrNull()
        }
        dao.insertWithTurns(
            TalkEntity(
                startedAt = result.startedAtMs,
                endedAt = result.endedAtMs,
                endReason = reason.name,
                frames = result.frames,
                contextLength = result.contextLength,
                filesVerified = result.filesTested,
                audioPath = audio,
            ),
            result.turns.map {
                TalkTurnEntity(
                    talkId = 0,
                    turnIndex = it.index,
                    startFrame = it.startFrame,
                    endFrame = it.endFrame,
                    backchannel = it.backchannel,
                    byItself = it.byItself,
                    text = it.text.trim(),
                    speechFrames = it.speechFrames,
                )
            },
        )
    }

    /** Deletes a talk, its turns and its audio. */
    suspend fun delete(id: Long) = withContext(io) {
        dao.talk(id)?.audioPath?.let { File(it).delete() }
        dao.delete(id)
    }

    /**
     * Saves each talk of [host] once when it ends. A clip pushed through the
     * file path ([TalkEnd.AUDIO_ENDED]) is a test or a demo, not a talk.
     */
    fun watch(host: DuplexHost, scope: CoroutineScope) {
        scope.launch {
            var saved = -1L
            host.state.collect { state ->
                if (state is TalkState.Ended && state.reason != TalkEnd.AUDIO_ENDED && state.result.startedAtMs != saved) {
                    saved = state.result.startedAtMs
                    runCatching { save(state.reason, state.result) }
                }
            }
        }
    }
}
