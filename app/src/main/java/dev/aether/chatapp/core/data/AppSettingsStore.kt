package dev.aether.chatapp.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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

    /** The backend rules the stored model rows were computed with (ModelRepository.BACKENDS_RULE_VERSION). */
    val backendsRules: Flow<Int> = data.data.map { it[BACKENDS_RULES] ?: 0 }

    suspend fun setBackendsRules(value: Int) {
        data.edit { it[BACKENDS_RULES] = value }
    }

    private companion object {
        val ALLOW_MOBILE = booleanPreferencesKey("allow_mobile_downloads")
        val SHOW_STATS = booleanPreferencesKey("show_chat_stats")
        val MINIMIZE_STATS = booleanPreferencesKey("minimize_chat_stats")
        val BACKENDS_RULES = intPreferencesKey("model_backends_rules")
    }
}
