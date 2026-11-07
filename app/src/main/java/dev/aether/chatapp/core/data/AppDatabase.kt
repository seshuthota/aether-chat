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

    @Query("UPDATE downloads SET bytesDone = :bytes WHERE id = :id AND state = :state")
    suspend fun updateBytesWhenIn(id: String, bytes: Long, state: String)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: String)
}

@Database(entities = [ModelEntity::class, DownloadEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun models(): ModelDao
    abstract fun downloads(): DownloadDao
}
