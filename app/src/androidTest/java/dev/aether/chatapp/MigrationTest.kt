package dev.aether.chatapp

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.data.AppDatabase
import dev.aether.chatapp.core.data.MIGRATION_1_2
import dev.aether.chatapp.core.data.MIGRATION_2_3
import dev.aether.chatapp.core.data.MIGRATION_3_4
import dev.aether.chatapp.core.data.MIGRATION_4_5
import dev.aether.chatapp.core.data.MIGRATION_5_6
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val db = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun migratesFrom1To2() {
        helper.createDatabase(db, 1).apply {
            execSQL(
                "INSERT INTO models (id, name, family, architecture, fileType, path, sizeBytes, " +
                    "sha256, source, contextLength, backends, addedAt, lastUsedAt) " +
                    "VALUES ('m', 'Model', 'Qwen2', 'qwen2', 'Q4_0', '/m.gguf', 1, NULL, 'local', " +
                    "4096, 7, 1, NULL)",
            )
            close()
        }

        helper.runMigrationsAndValidate(db, 2, true, MIGRATION_1_2).use { database ->
            database.query("SELECT COUNT(*) FROM conversations").use { cursor ->
                cursor.moveToFirst()
                assertEquals(0, cursor.getInt(0))
            }
            database.query("SELECT COUNT(*) FROM models").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1, cursor.getInt(0))
            }
            database.query(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'model_settings'",
            ).use { cursor ->
                assertEquals(1, cursor.count)
            }
        }
    }

    /** Untouched old defaults follow the family's sampling; a user's own values stay. */
    @Test
    fun migratesFrom2To3() {
        helper.createDatabase(db, 2).apply {
            val row = "INSERT INTO model_settings (modelId, backend, cores, contextLength, systemPrompt, " +
                "temperature, topP, maxTokens, thinking, lookup, useFamilyDefaults, fixedSeed) VALUES "
            execSQL(row + "('old', 'CPU', '2-7', 4096, NULL, 0.7, 0.9, 512, -1, 0, 0, NULL)")
            execSQL(row + "('mine', 'CPU', '2-7', 4096, NULL, 0.3, 0.9, 512, -1, 0, 0, NULL)")
            close()
        }

        helper.runMigrationsAndValidate(db, 3, true, MIGRATION_2_3).use { database ->
            database.query("SELECT modelId, useFamilyDefaults FROM model_settings ORDER BY modelId").use { cursor ->
                cursor.moveToFirst()
                assertEquals("mine", cursor.getString(0))
                assertEquals(0, cursor.getInt(1))
                cursor.moveToNext()
                assertEquals("old", cursor.getString(0))
                assertEquals(1, cursor.getInt(1))
            }
        }
    }

    /** Talk's history (M6): the two tables arrive empty and every chat stays. */
    @Test
    fun migratesFrom3To4() {
        helper.createDatabase(db, 3).apply {
            execSQL(
                "INSERT INTO conversations (id, title, modelId, modelName, systemPrompt, createdAt, updatedAt, trimmed) " +
                    "VALUES (1, 'Chess', NULL, NULL, NULL, 1, 1, 0)",
            )
            close()
        }
        helper.runMigrationsAndValidate(db, 4, true, MIGRATION_3_4).use { database ->
            database.query("SELECT COUNT(*) FROM conversations").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1, cursor.getInt(0))
            }
            database.execSQL(
                "INSERT INTO talks (startedAt, endedAt, endReason, frames, contextLength, filesVerified, audioPath) " +
                    "VALUES (1, 2, 'STOPPED', 131, 4096, 1, NULL)",
            )
            database.execSQL(
                "INSERT INTO talk_turns (talkId, turnIndex, startFrame, endFrame, backchannel, byItself, text, speechFrames) " +
                    "VALUES (1, 0, 58, 118, 0, 1, 'Canberra.', 60)",
            )
            database.execSQL("PRAGMA foreign_keys = ON")
            database.execSQL("DELETE FROM talks")
            database.query("SELECT COUNT(*) FROM talk_turns").use { cursor ->
                cursor.moveToFirst()
                assertEquals("a talk's turns go with it", 0, cursor.getInt(0))
            }
        }
    }

    /** Mixture-of-experts models: every setting and message stays, the new columns are empty. */
    @Test
    fun migratesFrom4To5() {
        helper.createDatabase(db, 4).apply {
            execSQL(
                "INSERT INTO model_settings (modelId, backend, cores, contextLength, systemPrompt, temperature, topP, " +
                    "maxTokens, thinking, lookup, useFamilyDefaults, fixedSeed) " +
                    "VALUES ('m', 'GPU', '2-7', 2048, NULL, 0.3, 0.9, 512, -1, 0, 0, NULL)",
            )
            execSQL(
                "INSERT INTO messages (conversationId, position, role, content, state, decodeTokens, createdAt) " +
                    "VALUES (1, 0, 'ASSISTANT', 'Hello', 'COMPLETE', 7, 1)",
            )
            close()
        }
        helper.runMigrationsAndValidate(db, 5, true, MIGRATION_4_5).use { database ->
            database.query("SELECT backend, contextLength, expertCacheMb FROM model_settings").use { cursor ->
                cursor.moveToFirst()
                assertEquals("GPU", cursor.getString(0))
                assertEquals(2048, cursor.getInt(1))
                assertEquals(true, cursor.isNull(2))
            }
            database.query("SELECT content, decodeTokens, expertHits, expertWaitMs FROM messages").use { cursor ->
                cursor.moveToFirst()
                assertEquals("Hello", cursor.getString(0))
                assertEquals(7, cursor.getInt(1))
                assertEquals(true, cursor.isNull(2) && cursor.isNull(3))
            }
        }
    }

    /** Visible thinking: older messages stay, without any. */
    @Test
    fun migratesFrom5To6() {
        helper.createDatabase(db, 5).apply {
            execSQL(
                "INSERT INTO messages (conversationId, position, role, content, state, decodeTokens, expertHits, createdAt) " +
                    "VALUES (1, 0, 'ASSISTANT', 'Hello', 'COMPLETE', 7, 9, 1)",
            )
            close()
        }
        helper.runMigrationsAndValidate(db, 6, true, MIGRATION_5_6).use { database ->
            database.query("SELECT content, expertHits, thinking, thinkingMs FROM messages").use { cursor ->
                cursor.moveToFirst()
                assertEquals("Hello", cursor.getString(0))
                assertEquals(9, cursor.getInt(1))
                assertEquals(true, cursor.isNull(2) && cursor.isNull(3))
            }
        }
    }
}
