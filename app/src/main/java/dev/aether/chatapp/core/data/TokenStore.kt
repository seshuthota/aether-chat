package dev.aether.chatapp.core.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.first

private val Context.settingsStore by preferencesDataStore(name = "settings")

/**
 * The Hugging Face token, encrypted with an AES key held by the Android
 * Keystore (PLAN.md 7.3). Only the token's ciphertext lives in DataStore.
 */
class TokenStore(context: Context) {
    private val appContext = context.applicationContext
    private val key = stringPreferencesKey("hf_token")

    @Volatile
    private var cached: String? = null

    suspend fun load(): String? {
        cached = read(key)
        return cached
    }

    /** The in-memory copy for the synchronous OkHttp token provider. */
    fun current(): String? = cached

    suspend fun save(token: String?) {
        cached = write(key, token)
    }

    /**
     * Drops a key an older build stored under [name]. The value is encrypted
     * with the Keystore key, so this deletes it without reading it.
     */
    suspend fun removeStoredKey(name: String) {
        val pref = stringPreferencesKey(name)
        if (appContext.settingsStore.data.first().contains(pref)) {
            appContext.settingsStore.edit { it.remove(pref) }
        }
    }

    private suspend fun read(pref: androidx.datastore.preferences.core.Preferences.Key<String>): String? {
        val stored = appContext.settingsStore.data.first()[pref]
        val value = stored?.let { encoded -> runCatching { decrypt(encoded) }.getOrNull() }
        if (stored != null && value == null) {
            // The Keystore key was invalidated (a backup restore, a lock
            // change): drop the unreadable ciphertext.
            appContext.settingsStore.edit { it.remove(pref) }
        }
        return value
    }

    private suspend fun write(pref: androidx.datastore.preferences.core.Preferences.Key<String>, token: String?): String? {
        val clean = token?.trim()?.takeIf { it.isNotEmpty() }
        appContext.settingsStore.edit { prefs ->
            if (clean == null) prefs.remove(pref) else prefs[pref] = encrypt(clean)
        }
        return clean
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        require(bytes.size > IV_BYTES) { "token ciphertext is too short" }
        val iv = bytes.copyOfRange(0, IV_BYTES)
        val encrypted = bytes.copyOfRange(IV_BYTES, bytes.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "aether-hf-token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
