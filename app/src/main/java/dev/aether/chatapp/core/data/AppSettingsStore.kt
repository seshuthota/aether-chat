package dev.aether.chatapp.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appSettingsDataStore by preferencesDataStore(name = "app_settings")

class AppSettingsStore(context: Context) {
    private val data = context.applicationContext.appSettingsDataStore

    val allowMobileData: Flow<Boolean> = data.data.map { it[ALLOW_MOBILE] ?: false }

    suspend fun setAllowMobileData(value: Boolean) {
        data.edit { it[ALLOW_MOBILE] = value }
    }

    /** The speed, token, memory and context panel above the composer. */
    val showStats: Flow<Boolean> = data.data.map { it[SHOW_STATS] ?: true }

    suspend fun setShowStats(value: Boolean) {
        data.edit { it[SHOW_STATS] = value }
    }

    /** Whether that panel is collapsed to one line. */
    val minimizeStats: Flow<Boolean> = data.data.map { it[MINIMIZE_STATS] ?: false }

    suspend fun setMinimizeStats(value: Boolean) {
        data.edit { it[MINIMIZE_STATS] = value }
    }

    /**
     * Web search for the agent's tool. Off until the user turns it on:
     * a query and the pages' titles leave the phone.
     */
    val allowWebSearch: Flow<Boolean> = data.data.map { it[ALLOW_WEB_SEARCH] ?: false }

    suspend fun setAllowWebSearch(value: Boolean) {
        data.edit { it[ALLOW_WEB_SEARCH] = value }
    }

    /**
     * The rest of the agent: list, read, write, edit and run code.
     * Writes wait for an accepted diff. Off until the user turns it on.
     */
    val agent: Flow<Boolean> = data.data.map { it[AGENT] ?: false }

    suspend fun setAgent(value: Boolean) {
        data.edit { it[AGENT] = value }
    }

    /** The backend rules the stored model rows were computed with (ModelRepository.BACKENDS_RULE_VERSION). */
    val backendsRules: Flow<Int> = data.data.map { it[BACKENDS_RULES] ?: 0 }

    suspend fun setBackendsRules(value: Int) {
        data.edit { it[BACKENDS_RULES] = value }
    }

    /**
     * When the user accepted the LFM3 Duplex license (epoch ms), or null.
     * The weights, clips and ear head are a non-commercial research
     * release; no import happens before this is set (PLAN.md rule 6).
     */
    val duplexLicenseAcceptedAt: Flow<Long?> = data.data.map { it[DUPLEX_LICENSE] }

    suspend fun acceptDuplexLicense(atMs: Long) {
        data.edit { it[DUPLEX_LICENSE] = atMs }
    }

    /** Developer option: Talk reads `getExternalFilesDir(null)/duplex/` (for `adb push`) instead of the imported files. */
    val talkAdbFolder: Flow<Boolean> = data.data.map { it[TALK_ADB_FOLDER] ?: false }

    suspend fun setTalkAdbFolder(value: Boolean) {
        data.edit { it[TALK_ADB_FOLDER] = value }
    }

    /** Developer option, debug builds only: Bluetooth headphones may start a talk, for T5's measurement. */
    val talkBluetooth: Flow<Boolean> = data.data.map { it[TALK_BLUETOOTH] ?: false }

    suspend fun setTalkBluetooth(value: Boolean) {
        data.edit { it[TALK_BLUETOOTH] = value }
    }

    /** Talk: Android's on-device recognizer writes down what the user says (on by default). */
    val talkTranscribe: Flow<Boolean> = data.data.map { it[TALK_TRANSCRIBE] ?: true }

    suspend fun setTalkTranscribe(value: Boolean) {
        data.edit { it[TALK_TRANSCRIBE] = value }
    }

    /** Where Talk runs the model: a [dev.aether.chatapp.core.duplex.TalkDevice] name; AUTO by default. */
    val talkDevice: Flow<String> = data.data.map { it[TALK_DEVICE] ?: "AUTO" }

    suspend fun setTalkDevice(value: String) {
        data.edit { it[TALK_DEVICE] = value }
    }

    /** Talk's context (decision 3): 4096 (about 2.5 minutes of talk) by default; 8192 is offered with a warning. */
    val talkContext: Flow<Int> = data.data.map { it[TALK_CONTEXT] ?: 4096 }

    suspend fun setTalkContext(value: Int) {
        data.edit { it[TALK_CONTEXT] = value }
    }

    /** Talk's murmurs (decision 6): on, the reference's champion. */
    val talkBackchannels: Flow<Boolean> = data.data.map { it[TALK_BACKCHANNELS] ?: true }

    suspend fun setTalkBackchannels(value: Boolean) {
        data.edit { it[TALK_BACKCHANNELS] = value }
    }

    /** Whether a talk's audio is kept with its history (decision 4): off. It is the user's voice. */
    val talkRecord: Flow<Boolean> = data.data.map { it[TALK_RECORD] ?: false }

    suspend fun setTalkRecord(value: Boolean) {
        data.edit { it[TALK_RECORD] = value }
    }

    private companion object {
        val ALLOW_MOBILE = booleanPreferencesKey("allow_mobile_downloads")
        val SHOW_STATS = booleanPreferencesKey("show_chat_stats")
        val MINIMIZE_STATS = booleanPreferencesKey("minimize_chat_stats")
        val ALLOW_WEB_SEARCH = booleanPreferencesKey("allow_web_search")
        val AGENT = booleanPreferencesKey("agent_tools")
        val BACKENDS_RULES = intPreferencesKey("model_backends_rules")
        val DUPLEX_LICENSE = longPreferencesKey("duplex_license_accepted_at")
        val TALK_ADB_FOLDER = booleanPreferencesKey("talk_adb_folder")
        val TALK_BLUETOOTH = booleanPreferencesKey("talk_bluetooth")
        val TALK_TRANSCRIBE = booleanPreferencesKey("talk_transcribe")
        val TALK_CONTEXT = intPreferencesKey("talk_context")
        val TALK_DEVICE = stringPreferencesKey("talk_device")
        val TALK_BACKCHANNELS = booleanPreferencesKey("talk_backchannels")
        val TALK_RECORD = booleanPreferencesKey("talk_record")
    }
}
