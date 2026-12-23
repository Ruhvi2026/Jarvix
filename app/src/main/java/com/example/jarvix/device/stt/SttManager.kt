package com.example.jarvix.device.stt

import android.content.Context
import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttError
import com.example.jarvix.domain.provider.SttProvider
import com.example.jarvix.domain.provider.SttResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Locale match level for sorting candidate providers based on requested language tag.
 */
enum class LocaleMatchLevel {
    EXACT,          // Exact locale tag match (e.g. "bn-IN" matches "bn-IN")
    LANGUAGE_ONLY,  // ISO language code match (e.g. "bn-IN" matches "bn" or "bn-BD")
    GENERIC,        // General locale support or empty locale specification
    NONE            // Provider unavailable or unsupported locale
}

/**
 * Manages multiple [SttProvider] instances (`AndroidNativeSttProvider`, `GoogleVoiceSttProvider`, `WhisperSttProvider`).
 * Handles language routing (e.g. Bengali `bn-IN` vs English `en-US`) and automatic fallback if active provider fails.
 *
 * @param providers List of managed STT providers.
 * @param ioDispatcher Dispatcher for asynchronous operations and provider selection.
 */
class SttManager @JvmOverloads constructor(
    val providers: List<SttProvider>,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    @Volatile
    private var preferredProviderId: String? = null

    @Volatile
    private var currentActiveProvider: SttProvider? = null

    @Volatile
    private var forceOffline: Boolean = false

    @Volatile
    private var activeFallbackJob: kotlinx.coroutines.Job? = null

    private val managerScope = CoroutineScope(ioDispatcher + SupervisorJob())

    companion object {
        /**
         * Creates a default instance of [SttManager] initialized with standard providers:
         * [GoogleVoiceSttProvider], [AndroidNativeSttProvider], and [WhisperSttProvider].
         */
        fun createDefault(
            context: Context,
            whisperEndpointUrl: String = WhisperSttProvider.DEFAULT_ENDPOINT_URL,
            whisperApiKey: String = "",
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): SttManager {
            val googleVoice = GoogleVoiceSttProvider(context)
            val androidNative = AndroidNativeSttProvider(context)
            val whisper = WhisperSttProvider(
                endpointUrl = whisperEndpointUrl,
                apiKey = whisperApiKey,
                ioDispatcher = ioDispatcher
            )
            return SttManager(
                providers = listOf(googleVoice, androidNative, whisper),
                ioDispatcher = ioDispatcher
            )
        }
    }

    /**
     * Toggles force offline mode for STT operations.
     */
    fun setForceOffline(enabled: Boolean) {
        forceOffline = enabled
    }

    /**
     * Indicates whether force offline mode is enabled.
     */
    fun isForceOffline(): Boolean = forceOffline

    /**
     * Checks if a provider is capable of running offline (AndroidNativeSttProvider or local Whisper).
     */
    fun isOfflineCapableProvider(provider: SttProvider): Boolean {
        if (provider is WhisperSttProvider) {
            return com.example.jarvix.domain.provider.CloudGatewayLlmProvider.isLoopbackUrl(provider.endpointUrl)
        }
        val id = provider.getProviderId().lowercase()
        return provider.isOfflineCapable ||
                provider is AndroidNativeSttProvider ||
                id == "android_native_stt" ||
                id == "system_native"
    }

    /**
     * Gets the currently active STT provider handling audio input.
     */
    fun getActiveProvider(): SttProvider? = currentActiveProvider

    /**
     * Gets the manually preferred provider ID, if set.
     */
    fun getPreferredProviderId(): String? = preferredProviderId

    /**
     * Sets or clears the preferred provider ID.
     */
    fun setPreferredProviderId(providerId: String?) {
        preferredProviderId = providerId
    }

    /**
     * Retrieves all STT providers that report [SttProvider.isAvailable] == true.
     * When [isForceOffline] is enabled, filters out online-only providers.
     */
    suspend fun getAvailableProviders(): List<SttProvider> = withContext(ioDispatcher) {
        providers.filter { provider ->
            if (forceOffline && !isOfflineCapableProvider(provider)) {
                return@filter false
            }
            try {
                provider.isAvailable()
            } catch (_: Exception) {
                false
            }
        }
    }

    /**
     * Resolves an ordered list of candidate [SttProvider] instances for a requested [locale].
     *
     * Language routing & offline fallback logic:
     * 1. Filters for available providers (obeying force offline mode).
     * 2. Calculates [LocaleMatchLevel] for each provider.
     * 3. Prioritizes manually set [preferredProviderId] if available and valid.
     * 4. Orders candidates by offline suitability and match quality.
     */
    suspend fun getCandidateProviders(locale: String?): List<SttProvider> = withContext(ioDispatcher) {
        val available = getAvailableProviders()
        if (available.isEmpty()) return@withContext emptyList()

        val targetLocale = locale?.trim()?.lowercase() ?: ""
        val targetLang = extractLanguageCode(targetLocale)

        val providerMatches = available.map { provider ->
            val matchLevel = computeLocaleMatchLevel(provider, targetLocale, targetLang)
            Pair(provider, matchLevel)
        }.filter { it.second != LocaleMatchLevel.NONE }

        val sortedCandidates = providerMatches.sortedWith { (p1, match1), (p2, match2) ->
            val prefId = preferredProviderId
            if (prefId != null) {
                if (p1.getProviderId() == prefId && p2.getProviderId() != prefId) return@sortedWith -1
                if (p2.getProviderId() == prefId && p1.getProviderId() != prefId) return@sortedWith 1
            }
            if (forceOffline) {
                val off1 = isOfflineCapableProvider(p1)
                val off2 = isOfflineCapableProvider(p2)
                if (off1 && !off2) return@sortedWith -1
                if (off2 && !off1) return@sortedWith 1
            }
            match1.compareTo(match2)
        }.map { it.first }

        if (sortedCandidates.isEmpty()) {
            available
        } else {
            sortedCandidates
        }
    }

    /**
     * Selects the single best [SttProvider] for the requested [locale].
     */
    suspend fun selectProviderForLocale(locale: String?): SttProvider? {
        return getCandidateProviders(locale).firstOrNull()
    }

    /**
     * Starts speech recognition with language routing and automatic provider fallback.
     *
     * @param locale BCP 47 language tag (e.g. "bn-IN", "en-US") or null.
     * @param callback Listener for partial/final results, audio levels, and errors.
     */
    suspend fun startListening(locale: String? = null, callback: SttCallback) {
        val candidates = getCandidateProviders(locale)
        if (candidates.isEmpty()) {
            callback.onError(
                SttError.ProviderUnavailable("No available STT providers found for locale '$locale'")
            )
            return
        }

        executeProviderWithFallback(candidates, 0, locale, callback)
    }

    /**
     * Executes speech recognition on candidate at [index], attempting automatic fallback
     * to next candidate if an error occurs before any partial/final result is produced.
     */
    private suspend fun executeProviderWithFallback(
        candidates: List<SttProvider>,
        index: Int,
        locale: String?,
        clientCallback: SttCallback
    ) {
        if (index >= candidates.size) {
            clientCallback.onError(
                SttError.ProviderUnavailable("All STT providers failed for locale '$locale'")
            )
            return
        }

        val provider = candidates[index]
        currentActiveProvider = provider

        val hasProducedResult = java.util.concurrent.atomic.AtomicBoolean(false)

        val wrappingCallback = object : SttCallback {
            override fun onPartialResult(partialText: String) {
                hasProducedResult.set(true)
                clientCallback.onPartialResult(partialText)
            }

            override fun onFinalResult(result: SttResult) {
                hasProducedResult.set(true)
                clientCallback.onFinalResult(result)
            }

            override fun onAudioLevelChanged(levelRms: Float) {
                clientCallback.onAudioLevelChanged(levelRms)
            }

            override fun onError(error: SttError) {
                if (!hasProducedResult.get() && index + 1 < candidates.size) {
                    currentActiveProvider = null
                    activeFallbackJob = managerScope.launch {
                        executeProviderWithFallback(candidates, index + 1, locale, clientCallback)
                    }
                } else {
                    clientCallback.onError(error)
                }
            }
        }

        try {
            provider.startListening(locale, wrappingCallback)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!hasProducedResult.get() && index + 1 < candidates.size) {
                currentActiveProvider = null
                executeProviderWithFallback(candidates, index + 1, locale, clientCallback)
            } else {
                clientCallback.onError(
                    SttError(
                        code = -1,
                        message = "Exception in STT provider '${provider.getProviderId()}': ${e.message}",
                        cause = e
                    )
                )
            }
        }
    }

    /**
     * Requests the active provider to stop listening and output final recognition results.
     */
    suspend fun stopListening() {
        withContext(ioDispatcher) {
            currentActiveProvider?.stopListening()
        }
    }

    /**
     * Cancels active speech recognition immediately.
     */
    suspend fun cancelListening() {
        activeFallbackJob?.cancel()
        activeFallbackJob = null
        withContext(ioDispatcher) {
            currentActiveProvider?.cancelListening()
            currentActiveProvider = null
        }
    }

    /**
     * Immediately cancels any active session using the manager scope (safe from Compose onDispose).
     */
    fun cancelListeningAsync() {
        activeFallbackJob?.cancel()
        activeFallbackJob = null
        val provider = currentActiveProvider
        currentActiveProvider = null
        if (provider != null) {
            managerScope.launch {
                try {
                    provider.cancelListening()
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun release() {
        cancelListeningAsync()
        providers.forEach { it.release() }
    }

    private suspend fun computeLocaleMatchLevel(
        provider: SttProvider,
        targetLocale: String,
        targetLang: String
    ): LocaleMatchLevel {
        if (targetLocale.isEmpty()) return LocaleMatchLevel.GENERIC

        val supported = try {
            provider.getSupportedLocales().map { it.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }

        if (supported.isEmpty()) return LocaleMatchLevel.GENERIC

        if (supported.contains(targetLocale)) {
            return LocaleMatchLevel.EXACT
        }

        val hasLangMatch = supported.any { loc ->
            val lang = extractLanguageCode(loc)
            lang.isNotEmpty() && lang == targetLang
        }
        if (hasLangMatch) {
            return LocaleMatchLevel.LANGUAGE_ONLY
        }

        return LocaleMatchLevel.GENERIC
    }

    private fun extractLanguageCode(localeStr: String): String {
        return localeStr.substringBefore("-").substringBefore("_")
    }
}
