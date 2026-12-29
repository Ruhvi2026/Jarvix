package com.example.jarvix.data.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.authSessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "jarvis_auth_session")

data class AuthSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val email: String?,
    val expiresAtEpochSec: Long
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        expiresAtEpochSec <= nowEpochSec + 30L
}

/**
 * Android Keystore-backed AES-256-GCM session storage for Jarvis Supabase Auth tokens.
 * Tokens are never stored in plaintext preferences or written to logs.
 */
class AuthSessionStore(private val context: Context) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "jarvis_auth_session_master_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val SEP = ":"

        private val ENC_ACCESS_TOKEN = stringPreferencesKey("enc_access_token")
        private val ENC_REFRESH_TOKEN = stringPreferencesKey("enc_refresh_token")
        private val USER_ID = stringPreferencesKey("user_id")
        private val USER_EMAIL = stringPreferencesKey("user_email")
        private val EXPIRES_AT = longPreferencesKey("expires_at_epoch_sec")
        private val INSTALL_DEVICE_ID = stringPreferencesKey("install_device_id")
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            .apply { init(spec) }
            .generateKey()
    }

    private fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val ct = Base64.encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        return "$iv$SEP$ct"
    }

    private fun decrypt(payload: String): String {
        if (payload.isEmpty()) return ""
        return try {
            val parts = payload.split(SEP, limit = 2)
            if (parts.size != 2) return ""
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    private val prefsFlow: Flow<Preferences> = context.authSessionDataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    val sessionFlow: Flow<AuthSession?> = prefsFlow.map { prefs ->
        val access = decrypt(prefs[ENC_ACCESS_TOKEN].orEmpty())
        val refresh = decrypt(prefs[ENC_REFRESH_TOKEN].orEmpty())
        val uid = prefs[USER_ID].orEmpty()
        if (access.isBlank() || uid.isBlank()) null
        else AuthSession(
            accessToken = access,
            refreshToken = refresh,
            userId = uid,
            email = prefs[USER_EMAIL],
            expiresAtEpochSec = prefs[EXPIRES_AT] ?: 0L
        )
    }

    suspend fun getSession(): AuthSession? = sessionFlow.firstOrNull()

    suspend fun saveSession(session: AuthSession) {
        context.authSessionDataStore.edit {
            it[ENC_ACCESS_TOKEN] = encrypt(session.accessToken)
            it[ENC_REFRESH_TOKEN] = encrypt(session.refreshToken)
            it[USER_ID] = session.userId
            if (!session.email.isNullOrBlank()) it[USER_EMAIL] = session.email else it.remove(USER_EMAIL)
            it[EXPIRES_AT] = session.expiresAtEpochSec
        }
    }

    suspend fun clearSession() {
        context.authSessionDataStore.edit {
            it.remove(ENC_ACCESS_TOKEN)
            it.remove(ENC_REFRESH_TOKEN)
            it.remove(USER_ID)
            it.remove(USER_EMAIL)
            it.remove(EXPIRES_AT)
        }
    }

    /** Random per-installation ID (no IMEI, phone number, or hardware identifier). */
    suspend fun getOrCreateDeviceId(): String {
        val existing = prefsFlow.firstOrNull()?.get(INSTALL_DEVICE_ID)
        if (!existing.isNullOrBlank()) return existing
        val created = "jarvis-${UUID.randomUUID()}"
        context.authSessionDataStore.edit { it[INSTALL_DEVICE_ID] = created }
        return created
    }
}
