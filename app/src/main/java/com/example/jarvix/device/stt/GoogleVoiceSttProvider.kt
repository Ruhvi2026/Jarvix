package com.example.jarvix.device.stt

import android.content.ComponentName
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
 * Implementation of [SttProvider] that specifically targets Google Voice Typing service
 * (`com.google.android.googlequicksearchbox`) via [SpeechRecognizer.createSpeechRecognizer]
 * with [ComponentName], gracefully falling back to system default [SpeechRecognizer]
 * if Google Voice Typing service is not installed or available on the device.
 */
class GoogleVoiceSttProvider @JvmOverloads constructor(
    private val context: Context,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val mainHandler: Handler? = null,
    private val googleComponentChecker: ((Context, ComponentName) -> Boolean)? = null,
    private val isRecognitionAvailableCheck: ((Context) -> Boolean)? = null,
    private val recognizerAdapterFactory: ((Context, ComponentName?) -> SpeechRecognizerAdapter)? = null,
    private val defaultLocaleSupplier: () -> Locale = { Locale.getDefault() },
    private val bundleExtractor: BundleExtractor = RealBundleExtractor()
) : SttProvider {

    companion object {
        const val GOOGLE_PACKAGE_NAME = "com.google.android.googlequicksearchbox"
        const val GOOGLE_SERVICE_CLASS = "com.google.android.voicesearch.service.SpeechRecognitionService"
        val GOOGLE_SPEECH_COMPONENT = ComponentName(GOOGLE_PACKAGE_NAME, GOOGLE_SERVICE_CLASS)
    }

    private var activeRecognizerAdapter: SpeechRecognizerAdapter? = null
    private var isUsingGoogleComponentInternal: Boolean = false

    override fun getProviderId(): String = "google_voice_stt"

    override fun getProviderName(): String = "Google Voice Speech Recognizer"

    /**
     * Indicates whether the Google Voice Typing service component was used during the active or most recent session.
     */
    fun isUsingGoogleComponent(): Boolean = isUsingGoogleComponentInternal

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        isRecognitionAvailableCheck?.invoke(context)
            ?: SpeechRecognizer.isRecognitionAvailable(context)
    }

    override suspend fun getSupportedLocales(): List<String> {
        return listOf("en-US", "en-IN", "bn-IN", "hi-IN", "es-ES", "fr-FR", "de-DE", "zh-CN", "ja-JP", "ar-SA")
    }

    internal fun checkGoogleComponentAvailable(): Boolean {
        return googleComponentChecker?.invoke(context, GOOGLE_SPEECH_COMPONENT)
            ?: try {
                val intent = Intent("android.speech.RecognitionService").setComponent(GOOGLE_SPEECH_COMPONENT)
                val services = context.packageManager.queryIntentServices(intent, 0)
                services.isNotEmpty()
            } catch (_: Exception) {
                false
            }
    }

    override suspend fun startListening(locale: String?, callback: SttCallback) {
        val targetLocale = resolveLocale(locale)
        val intent = buildRecognizerIntent(targetLocale)

        withContext(mainDispatcher) {
            cancelActiveRecognizerInternal()

            val tryGoogle = checkGoogleComponentAvailable()
            var adapter: SpeechRecognizerAdapter? = null

            if (tryGoogle) {
                try {
                    adapter = recognizerAdapterFactory?.invoke(context, GOOGLE_SPEECH_COMPONENT)
                        ?: RealSpeechRecognizerAdapter(
                            SpeechRecognizer.createSpeechRecognizer(context, GOOGLE_SPEECH_COMPONENT)
                        )
                    isUsingGoogleComponentInternal = true
                } catch (_: Exception) {
                    // Gracefully fallback to system SpeechRecognizer if Google component creation fails
                    adapter = null
                    isUsingGoogleComponentInternal = false
                }
            }

            if (adapter == null) {
                adapter = recognizerAdapterFactory?.invoke(context, null)
                    ?: RealSpeechRecognizerAdapter(SpeechRecognizer.createSpeechRecognizer(context))
                isUsingGoogleComponentInternal = false
            }

            activeRecognizerAdapter = adapter

            val listener = createRecognitionListener(callback)
            adapter.setRecognitionListener(listener)

            val startRunnable = Runnable {
                adapter.startListening(intent)
            }
            mainHandler?.post(startRunnable) ?: startRunnable.run()
        }
    }

    override suspend fun stopListening() {
        withContext(mainDispatcher) {
            val stopRunnable = Runnable {
                activeRecognizerAdapter?.stopListening()
            }
            mainHandler?.post(stopRunnable) ?: stopRunnable.run()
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
                mainHandler?.post(cancelRunnable) ?: cancelRunnable.run()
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
            try {
                context.packageName?.let { pkg ->
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, pkg)
                }
            } catch (_: Exception) {
                // Ignore if context.packageName is unavailable (e.g. in test fake context)
            }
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
            else -> "Unknown Google STT error (code $code)"
        }
        return SttError(code = code, message = message)
    }
}
