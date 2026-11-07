package dev.aether.chatapp.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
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

    private companion object {
        val ALLOW_MOBILE = booleanPreferencesKey("allow_mobile_downloads")
    }
}
