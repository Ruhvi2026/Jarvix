package com.example.jarvix.data.datastore

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.encryptedSecretsDataStore: DataStore<Preferences> by preferencesDataStore(name = "jarvix_secrets")

/**
 * Android Keystore-backed AES-256-GCM encrypted store for sensitive API keys and bearer tokens.
 * Keys are encrypted on-device before being persisted and are never stored in plaintext.
 */
class EncryptedSecretsStore(private val context: Context) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "jarvix_api_secrets_master_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_SEPARATOR = ":"

        private val ENC_CLOUD_API_KEY = stringPreferencesKey("enc_cloud_api_key")
        private val ENC_WHISPER_API_KEY = stringPreferencesKey("enc_whisper_api_key")
        private val ENC_MOBILERUN_API_KEY = stringPreferencesKey("enc_mobilerun_api_key")
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).apply {
            init(spec)
        }.generateKey()
    }

    private fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val ciphertext = Base64.encodeToString(cipher.doFinal(plainText.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        return "$iv$IV_SEPARATOR$ciphertext"
    }

    private fun decrypt(payload: String): String {
        if (payload.isEmpty()) return ""
        return try {
            val parts = payload.split(IV_SEPARATOR, limit = 2)
            if (parts.size != 2) return ""
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    private val safePrefsFlow: Flow<Preferences> = context.encryptedSecretsDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    val cloudApiKeyFlow: Flow<String> = safePrefsFlow.map { prefs ->
        decrypt(prefs[ENC_CLOUD_API_KEY].orEmpty())
    }

    val whisperApiKeyFlow: Flow<String> = safePrefsFlow.map { prefs ->
        decrypt(prefs[ENC_WHISPER_API_KEY].orEmpty())
    }

    val mobileRunApiKeyFlow: Flow<String> = safePrefsFlow.map { prefs ->
        decrypt(prefs[ENC_MOBILERUN_API_KEY].orEmpty())
    }

    suspend fun setCloudApiKey(key: String) {
        val encrypted = if (key.isBlank()) "" else encrypt(key.trim())
        context.encryptedSecretsDataStore.edit { it[ENC_CLOUD_API_KEY] = encrypted }
    }

    suspend fun setWhisperApiKey(key: String) {
        val encrypted = if (key.isBlank()) "" else encrypt(key.trim())
        context.encryptedSecretsDataStore.edit { it[ENC_WHISPER_API_KEY] = encrypted }
    }

    suspend fun setMobileRunApiKey(key: String) {
        val encrypted = if (key.isBlank()) "" else encrypt(key.trim())
        context.encryptedSecretsDataStore.edit { it[ENC_MOBILERUN_API_KEY] = encrypted }
    }

    /**
     * One-time migration from legacy plaintext DataStore key into Keystore-encrypted storage.
     */
    suspend fun migrateLegacyCloudApiKeyIfNeeded(legacyDataStore: SystemMemoryDataStore) {
        val existingEncrypted = cloudApiKeyFlow.firstOrNull().orEmpty()
        val legacyPlain = legacyDataStore.readLegacyPlaintextCloudApiKey()
        if (legacyPlain.isNotBlank()) {
            if (existingEncrypted.isBlank()) {
                setCloudApiKey(legacyPlain)
            }
            legacyDataStore.clearLegacyPlaintextCloudApiKey()
        }
    }

    suspend fun clearAllSecrets() {
        context.encryptedSecretsDataStore.edit { it.clear() }
    }
}
