package com.example.jarvix.domain.provider

/**
 * Result model holding recognized text, confidence score, and optional alternate transcriptions.
 */
data class SttResult(
    val text: String,
    val confidence: Float = 1.0f,
    val alternates: List<String> = emptyList()
)

/**
 * Structured error details emitted during speech recognition.
 */
data class SttError(
    val code: Int,
    val message: String,
    val cause: Throwable? = null
) {
    companion object {
        const val CODE_PROVIDER_UNAVAILABLE = 1001
        const val CODE_CONFIGURATION_ERROR = 1002

        fun ProviderUnavailable(message: String = "STT provider is unavailable", cause: Throwable? = null): SttError =
            SttError(code = CODE_PROVIDER_UNAVAILABLE, message = message, cause = cause)

        fun ConfigurationError(message: String = "STT provider is misconfigured", cause: Throwable? = null): SttError =
            SttError(code = CODE_CONFIGURATION_ERROR, message = message, cause = cause)
    }
}

interface SttCallback {
    fun onPartialResult(partialText: String) {}
    fun onFinalResult(result: SttResult) {}
    fun onAudioLevelChanged(levelRms: Float) {}
    fun onError(error: SttError) {}
}

sealed interface SttEvent {
    data class PartialResult(val partialText: String) : SttEvent
    data class FinalResult(val result: SttResult) : SttEvent
    data class AudioLevelChanged(val levelRms: Float) : SttEvent
    data class Error(val error: SttError) : SttEvent
}

interface SttProvider {
    fun getProviderId(): String
    fun getProviderName(): String

    /**
     * True if recognition can operate without remote internet servers (safe for Force Offline mode).
     */
    val isOfflineCapable: Boolean get() = false

    suspend fun isAvailable(): Boolean
    suspend fun getSupportedLocales(): List<String>
    suspend fun startListening(locale: String? = null, callback: SttCallback)
    suspend fun stopListening()
    suspend fun cancelListening()
    fun release() {}
}
