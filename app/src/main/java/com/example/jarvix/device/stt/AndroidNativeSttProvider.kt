package com.example.jarvix.device.stt

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttError
import com.example.jarvix.domain.provider.SttProvider
import com.example.jarvix.domain.provider.SttResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Data model representing parameters for speech recognition Intent.
 */
data class RecognizerParams(
    val action: String = RecognizerIntent.ACTION_RECOGNIZE_SPEECH,
    val languageModel: String = RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
    val locale: String,
    val partialResults: Boolean = true,
    val maxResults: Int = 5
)

/**
 * Strategy interface for extracting data from [Bundle] in a unit-testable manner.
 */
interface BundleExtractor {
    fun getStringArrayList(bundle: Bundle?, key: String): ArrayList<String>?
    fun getFloatArray(bundle: Bundle?, key: String): FloatArray?
}

/**
 * Default implementation delegating to Android [Bundle] methods.
 */
class RealBundleExtractor : BundleExtractor {
    override fun getStringArrayList(bundle: Bundle?, key: String): ArrayList<String>? {
        return bundle?.getStringArrayList(key)
    }

    override fun getFloatArray(bundle: Bundle?, key: String): FloatArray? {
        return bundle?.getFloatArray(key)
    }
}

/**
 * Interface wrapping Android [SpeechRecognizer] calls for thread-safe execution and unit testing.
 */
interface SpeechRecognizerAdapter {
    fun setRecognitionListener(listener: RecognitionListener)
    fun startListening(intent: Intent)
    fun stopListening()
    fun cancel()
    fun destroy()
}

/**
 * Real implementation delegating directly to Android [SpeechRecognizer].
 */
class RealSpeechRecognizerAdapter(
    private val speechRecognizer: SpeechRecognizer
) : SpeechRecognizerAdapter {
    override fun setRecognitionListener(listener: RecognitionListener) {
        speechRecognizer.setRecognitionListener(listener)
    }

    override fun startListening(intent: Intent) {
        speechRecognizer.startListening(intent)
    }

    override fun stopListening() {
        speechRecognizer.stopListening()
    }

    override fun cancel() {
        speechRecognizer.cancel()
    }

    override fun destroy() {
        speechRecognizer.destroy()
    }
}

/**
 * Android native implementation of [SttProvider] wrapping Android [SpeechRecognizer].
 */
class AndroidNativeSttProvider @JvmOverloads constructor(
    private val context: Context,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val mainHandler: Handler? = null,
    private val recognizerAdapterFactory: ((Context) -> SpeechRecognizerAdapter)? = null,
    private val isRecognitionAvailableCheck: ((Context) -> Boolean)? = null,
    private val defaultLocaleSupplier: () -> Locale = { Locale.getDefault() },
    private val bundleExtractor: BundleExtractor = RealBundleExtractor()
) : SttProvider {

    private var activeRecognizerAdapter: SpeechRecognizerAdapter? = null

    override fun getProviderId(): String = "android_native_stt"

    override fun getProviderName(): String = "Android Native Speech Recognizer"

    override val isOfflineCapable: Boolean = true

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        isRecognitionAvailableCheck?.invoke(context)
            ?: SpeechRecognizer.isRecognitionAvailable(context)
    }

    override suspend fun getSupportedLocales(): List<String> {
        return listOf("en-US", "en-IN", "bn-IN", "hi-IN", "es-ES", "fr-FR", "de-DE", "zh-CN")
    }

    override suspend fun startListening(locale: String?, callback: SttCallback) {
        val targetLocale = resolveLocale(locale)
        val intent = buildRecognizerIntent(targetLocale)

        withContext(mainDispatcher) {
            cancelActiveRecognizerInternal()

            val adapter = recognizerAdapterFactory?.invoke(context)
                ?: RealSpeechRecognizerAdapter(SpeechRecognizer.createSpeechRecognizer(context))

            activeRecognizerAdapter = adapter

            val listener = createRecognitionListener(callback)
            adapter.setRecognitionListener(listener)

            val startRunnable = Runnable {
                adapter.startListening(intent)
            }
            if (mainHandler != null) {
                mainHandler.post(startRunnable)
            } else {
                startRunnable.run()
            }
        }
    }

    override suspend fun stopListening() {
        withContext(mainDispatcher) {
            val stopRunnable = Runnable {
                activeRecognizerAdapter?.stopListening()
            }
            if (mainHandler != null) {
                mainHandler.post(stopRunnable)
            } else {
                stopRunnable.run()
            }
        }
    }

    override suspend fun cancelListening() {
        withContext(mainDispatcher) {
            cancelActiveRecognizerInternal()
        }
    }

    private fun cancelActiveRecognizerInternal() {
        activeRecognizerAdapter?.let { adapter ->
            try {
                val cancelRunnable = Runnable {
                    try {
                        adapter.cancel()
                        adapter.destroy()
                    } catch (_: Exception) {
                        // Ignore exceptions during destruction
                    }
                }
                if (mainHandler != null) {
                    mainHandler.post(cancelRunnable)
                } else {
                    cancelRunnable.run()
                }
            } catch (_: Exception) {
                // Ignore safety wrapper exceptions
            } finally {
                activeRecognizerAdapter = null
            }
        }
    }

    internal fun resolveLocale(locale: String?): String {
        return if (!locale.isNullOrBlank()) {
            locale.trim()
        } else {
            defaultLocaleSupplier().toLanguageTag()
        }
    }

    internal fun buildRecognizerParams(locale: String): RecognizerParams {
        return RecognizerParams(
            action = RecognizerIntent.ACTION_RECOGNIZE_SPEECH,
            languageModel = RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            locale = locale,
            partialResults = true,
            maxResults = 5
        )
    }

    internal fun buildRecognizerIntent(locale: String): Intent {
        val params = buildRecognizerParams(locale)
        return Intent(params.action).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, params.languageModel)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, params.locale)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, params.partialResults)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, params.maxResults)
        }
    }

    internal fun createRecognitionListener(callback: SttCallback): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
                callback.onAudioLevelChanged(rmsdB)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                val sttError = mapErrorCodeToSttError(error)
                callback.onError(sttError)
            }

            override fun onResults(results: Bundle?) {
                val matches = bundleExtractor.getStringArrayList(results, SpeechRecognizer.RESULTS_RECOGNITION) ?: emptyList()
                val scores = bundleExtractor.getFloatArray(results, SpeechRecognizer.CONFIDENCE_SCORES)
                val text = matches.firstOrNull() ?: ""
                val confidence = scores?.firstOrNull() ?: 1.0f
                val alternates = if (matches.size > 1) matches.drop(1) else emptyList()

                callback.onFinalResult(
                    SttResult(
                        text = text,
                        confidence = confidence,
                        alternates = alternates
                    )
                )
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = bundleExtractor.getStringArrayList(partialResults, SpeechRecognizer.RESULTS_RECOGNITION)
                val partialText = matches?.firstOrNull() ?: ""
                if (partialText.isNotEmpty()) {
                    callback.onPartialResult(partialText)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }

    internal fun mapErrorCodeToSttError(code: Int): SttError {
        val message = when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
            SpeechRecognizer.ERROR_CLIENT -> "Client side error"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Insufficient permissions"
            SpeechRecognizer.ERROR_NETWORK -> "Network error"
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
            SpeechRecognizer.ERROR_NO_MATCH -> "No match found"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognition service busy"
            SpeechRecognizer.ERROR_SERVER -> "Server side error"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech input timeout"
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Too many requests"
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Server disconnected"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Language not supported"
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Language unavailable"
            else -> "Unknown STT error (code $code)"
        }
        return SttError(code = code, message = message)
    }
}
