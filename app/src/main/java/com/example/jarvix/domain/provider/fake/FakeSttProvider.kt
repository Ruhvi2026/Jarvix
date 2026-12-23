package com.example.jarvix.domain.provider.fake

import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttProvider
import com.example.jarvix.domain.provider.SttResult

/**
 * Test stub implementation of [SttProvider].
 */
class FakeSttProvider(
    private val id: String = "fake_stt_provider",
    private val name: String = "Fake STT Provider",
    var available: Boolean = true,
    var supportedLocalesList: List<String> = listOf("en-US", "es-ES", "fr-FR"),
    var simulatedTextResult: String = "Hello Jarvix"
) : SttProvider {

    private var isListeningState = false

    override fun getProviderId(): String = id

    override fun getProviderName(): String = name

    override suspend fun isAvailable(): Boolean = available

    override suspend fun getSupportedLocales(): List<String> = supportedLocalesList

    override suspend fun startListening(locale: String?, callback: SttCallback) {
        isListeningState = true
        callback.onAudioLevelChanged(5.0f)
        callback.onPartialResult(simulatedTextResult.take((simulatedTextResult.length / 2).coerceAtLeast(1)))
        callback.onFinalResult(SttResult(text = simulatedTextResult, confidence = 0.98f))
        isListeningState = false
    }

    override suspend fun stopListening() {
        isListeningState = false
    }

    override suspend fun cancelListening() {
        isListeningState = false
    }

    fun isListening(): Boolean = isListeningState
}
