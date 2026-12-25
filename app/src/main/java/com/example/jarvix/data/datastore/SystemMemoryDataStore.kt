package com.example.jarvix.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.jarvix.domain.agent.AgentOperationMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import com.example.jarvix.device.stt.WhisperSttProvider
import java.io.IOException

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "system_memory")

enum class CallConfirmationMode(val key: String, val label: String) {
    CONFIRM_BEFORE_CALL("confirm_before_call", "Confirm Before Call"),
    DIRECT_CALL("direct_call", "Direct Call");

    companion object {
        fun fromKey(key: String?): CallConfirmationMode {
            return entries.firstOrNull { it.key == key } ?: CONFIRM_BEFORE_CALL
        }
    }
}

enum class ActivationMode(val key: String, val label: String) {
    MANUAL_BUTTON("manual_button", "Button Only"),
    WAKE_WORD("wake_word", "Wake Word"),
    BOTH("both", "Both");

    companion object {
        fun fromKey(key: String?): ActivationMode {
            return entries.firstOrNull { it.key == key } ?: BOTH
        }
    }
}

enum class SearchEngine(val key: String, val label: String, val searchUrlPrefix: String) {
    DUCKDUCKGO("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q="),
    GOOGLE("google", "Google", "https://www.google.com/search?q="),
    WIKIPEDIA("wikipedia", "Wikipedia", "https://en.wikipedia.org/w/index.php?search="),
    BING("bing", "Bing", "https://www.bing.com/search?q=");

    companion object {
        fun fromKey(key: String?): SearchEngine {
            return entries.firstOrNull { it.key == key } ?: DUCKDUCKGO
        }
    }
}

class SystemMemoryDataStore(private val context: Context) {
    companion object {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val USER_NAME = stringPreferencesKey("user_name")
        val CLOUD_API_URL = stringPreferencesKey("cloud_api_url")
        val CLOUD_API_KEY = stringPreferencesKey("cloud_api_key")
        val CLOUD_MODEL_NAME = stringPreferencesKey("cloud_model_name")
        val LOCAL_MODEL_URI = stringPreferencesKey("local_model_uri")
        val CLOUD_CONSENT_GRANTED = booleanPreferencesKey("cloud_consent_granted")
        val DEFAULT_SEARCH_ENGINE = stringPreferencesKey("default_search_engine")
        val CALL_CONFIRMATION_MODE = stringPreferencesKey("call_confirmation_mode")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val HANDS_FREE_AUTO_LISTEN = booleanPreferencesKey("hands_free_auto_listen")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val BRIEF_MODE_ENABLED = booleanPreferencesKey("brief_mode_enabled")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val WHISPER_ENDPOINT_URL = stringPreferencesKey("whisper_endpoint_url")
        val WHISPER_MODEL_NAME = stringPreferencesKey("whisper_model_name")
        val MOBILERUN_BRIDGE_URL = stringPreferencesKey("mobilerun_bridge_url")
        val WAKE_WORD_ENGINE_MODE = stringPreferencesKey("wake_word_engine_mode")
        val AGENT_OPERATION_MODE = stringPreferencesKey("agent_operation_mode")
        val CUSTOM_BLOCKED_PACKAGES = stringSetPreferencesKey("custom_blocked_packages")
        val STRICT_ACTION_CONFIRMATION = booleanPreferencesKey("strict_action_confirmation")
        val DEFAULT_MUSIC_APP = stringPreferencesKey("default_music_app")
        val ACTIVATION_MODE = stringPreferencesKey("activation_mode")
    }

    private val encryptedSecrets: EncryptedSecretsStore by lazy {
        EncryptedSecretsStore(context.applicationContext)
    }

    private val safeData: Flow<Preferences> = context.dataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    val themeModeFlow: Flow<String> = safeData.map { it[THEME_MODE] ?: "system" }
    val notificationsEnabledFlow: Flow<Boolean> = safeData.map { it[NOTIFICATIONS_ENABLED] ?: true }
    val userNameFlow: Flow<String> = safeData.map { it[USER_NAME] ?: "User" }
    val cloudApiUrlFlow: Flow<String> = safeData.map { it[CLOUD_API_URL] ?: "https://api.openai.com/v1/chat/completions" }
    val cloudApiKeyFlow: Flow<String> = encryptedSecrets.cloudApiKeyFlow
    val cloudModelNameFlow: Flow<String> = safeData.map { it[CLOUD_MODEL_NAME] ?: "gpt-4o-mini" }
    val localModelUriFlow: Flow<String> = safeData.map { it[LOCAL_MODEL_URI] ?: "" }
    val cloudConsentGrantedFlow: Flow<Boolean> = safeData.map { it[CLOUD_CONSENT_GRANTED] ?: false }
    val defaultSearchEngineFlow: Flow<String> = safeData.map { it[DEFAULT_SEARCH_ENGINE] ?: SearchEngine.DUCKDUCKGO.key }
    val callConfirmationModeFlow: Flow<String> = safeData.map { it[CALL_CONFIRMATION_MODE] ?: CallConfirmationMode.CONFIRM_BEFORE_CALL.key }
    val ttsEnabledFlow: Flow<Boolean> = safeData.map { it[TTS_ENABLED] ?: true }
    val handsFreeAutoListenFlow: Flow<Boolean> = safeData.map { it[HANDS_FREE_AUTO_LISTEN] ?: true }
    val wakeWordEnabledFlow: Flow<Boolean> = safeData.map { it[WAKE_WORD_ENABLED] ?: false }
    val briefModeEnabledFlow: Flow<Boolean> = safeData.map { it[BRIEF_MODE_ENABLED] ?: false }
    val onboardingCompletedFlow: Flow<Boolean> = safeData.map { it[ONBOARDING_COMPLETED] ?: false }
    val whisperEndpointUrlFlow: Flow<String> = safeData.map { it[WHISPER_ENDPOINT_URL] ?: WhisperSttProvider.DEFAULT_ENDPOINT_URL }
    val whisperModelNameFlow: Flow<String> = safeData.map { it[WHISPER_MODEL_NAME] ?: WhisperSttProvider.DEFAULT_MODEL }
    val whisperApiKeyFlow: Flow<String> = encryptedSecrets.whisperApiKeyFlow
    val mobileRunBridgeUrlFlow: Flow<String> = safeData.map { it[MOBILERUN_BRIDGE_URL] ?: "" }
    val mobileRunApiKeyFlow: Flow<String> = encryptedSecrets.mobileRunApiKeyFlow
    val wakeWordEngineModeFlow: Flow<String> = safeData.map { it[WAKE_WORD_ENGINE_MODE] ?: com.example.jarvix.device.wake.WakeWordEngineMode.VAD_ACOUSTIC.key }
    val agentOperationModeFlow: Flow<String> = safeData.map { it[AGENT_OPERATION_MODE] ?: AgentOperationMode.DRIVE.key }
    val customBlockedPackagesFlow: Flow<Set<String>> = safeData.map { it[CUSTOM_BLOCKED_PACKAGES] ?: emptySet() }
    val strictActionConfirmationFlow: Flow<Boolean> = safeData.map { it[STRICT_ACTION_CONFIRMATION] ?: true }
    val defaultMusicAppFlow: Flow<String> = safeData.map { it[DEFAULT_MUSIC_APP] ?: DEFAULT_MUSIC_APP_AUTO }
    val activationModeFlow: Flow<String> = safeData.map {
        it[ACTIVATION_MODE] ?: if (it[WAKE_WORD_ENABLED] == true) ActivationMode.BOTH.key else ActivationMode.MANUAL_BUTTON.key
    }

    suspend fun migrateSecretsIfNeeded() {
        encryptedSecrets.migrateLegacyCloudApiKeyIfNeeded(this)
    }

    internal suspend fun readLegacyPlaintextCloudApiKey(): String =
        safeData.firstOrNull()?.get(CLOUD_API_KEY).orEmpty()

    internal suspend fun clearLegacyPlaintextCloudApiKey() {
        context.dataStore.edit { it.remove(CLOUD_API_KEY) }
    }

    suspend fun setThemeMode(mode: String) { context.dataStore.edit { it[THEME_MODE] = mode } }
    suspend fun setNotificationsEnabled(enabled: Boolean) { context.dataStore.edit { it[NOTIFICATIONS_ENABLED] = enabled } }
    suspend fun setUserName(name: String) { context.dataStore.edit { it[USER_NAME] = name } }
    suspend fun setCloudApiUrl(url: String) { context.dataStore.edit { it[CLOUD_API_URL] = url } }
    suspend fun setCloudApiKey(key: String) {
        encryptedSecrets.setCloudApiKey(key)
        clearLegacyPlaintextCloudApiKey()
    }
    suspend fun setCloudModelName(modelName: String) { context.dataStore.edit { it[CLOUD_MODEL_NAME] = modelName } }
    suspend fun setLocalModelUri(uri: String) { context.dataStore.edit { it[LOCAL_MODEL_URI] = uri } }
    suspend fun setCloudConsentGranted(granted: Boolean) { context.dataStore.edit { it[CLOUD_CONSENT_GRANTED] = granted } }
    suspend fun setDefaultSearchEngine(engineKey: String) { context.dataStore.edit { it[DEFAULT_SEARCH_ENGINE] = engineKey } }
    suspend fun setCallConfirmationMode(modeKey: String) { context.dataStore.edit { it[CALL_CONFIRMATION_MODE] = modeKey } }
    suspend fun setTtsEnabled(enabled: Boolean) { context.dataStore.edit { it[TTS_ENABLED] = enabled } }
    suspend fun setHandsFreeAutoListen(enabled: Boolean) { context.dataStore.edit { it[HANDS_FREE_AUTO_LISTEN] = enabled } }
    suspend fun setWakeWordEnabled(enabled: Boolean) { context.dataStore.edit { it[WAKE_WORD_ENABLED] = enabled } }
    suspend fun setBriefModeEnabled(enabled: Boolean) { context.dataStore.edit { it[BRIEF_MODE_ENABLED] = enabled } }
    suspend fun setOnboardingCompleted(completed: Boolean) { context.dataStore.edit { it[ONBOARDING_COMPLETED] = completed } }
    suspend fun setWhisperEndpointUrl(url: String) { context.dataStore.edit { it[WHISPER_ENDPOINT_URL] = url } }
    suspend fun setWhisperModelName(modelName: String) { context.dataStore.edit { it[WHISPER_MODEL_NAME] = modelName } }
    suspend fun setWhisperApiKey(key: String) { encryptedSecrets.setWhisperApiKey(key) }
    suspend fun setMobileRunBridgeUrl(url: String) { context.dataStore.edit { it[MOBILERUN_BRIDGE_URL] = url } }
    suspend fun setMobileRunApiKey(key: String) { encryptedSecrets.setMobileRunApiKey(key) }
    suspend fun setWakeWordEngineMode(modeKey: String) { context.dataStore.edit { it[WAKE_WORD_ENGINE_MODE] = modeKey } }
    suspend fun setAgentOperationMode(modeKey: String) { context.dataStore.edit { it[AGENT_OPERATION_MODE] = modeKey } }
    suspend fun setCustomBlockedPackages(packages: Set<String>) { context.dataStore.edit { it[CUSTOM_BLOCKED_PACKAGES] = packages } }
    suspend fun setStrictActionConfirmation(strict: Boolean) { context.dataStore.edit { it[STRICT_ACTION_CONFIRMATION] = strict } }
    suspend fun setDefaultMusicApp(packageName: String) { context.dataStore.edit { it[DEFAULT_MUSIC_APP] = packageName } }
    suspend fun setActivationMode(modeKey: String) {
        val mode = ActivationMode.fromKey(modeKey)
        context.dataStore.edit {
            it[ACTIVATION_MODE] = mode.key
            it[WAKE_WORD_ENABLED] = mode != ActivationMode.MANUAL_BUTTON
        }
    }

    suspend fun wipeCredentialsAndSettings() {
        encryptedSecrets.clearAllSecrets()
        context.dataStore.edit { it.clear() }
    }
}

const val DEFAULT_MUSIC_APP_AUTO = "auto"
