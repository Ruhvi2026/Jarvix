package com.example.jarvix.device.wake

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Pluggable wake-word detector interface so the app can run the zero-bloat Android
 * SpeechRecognizer keyword loop today and swap in Sherpa-ONNX / openWakeWord ONNX later.
 */
interface WakeWordEngine {
    fun isAvailable(): Boolean
    fun start(onDetected: (String) -> Unit)
    fun pause()
    fun resume()
    fun stop()
}

/**
 * Matches "JarviX" / "Jarvis" (English or Bengali) in partial/final STT transcripts.
 */
object WakeWordMatcher {
    private val WAKE_REGEX = Regex(
        """(?i)\b(hey\s+|hi\s+|ok\s+|okay\s+)?(jarvix|jarvis|jarvish|jarves|jarviks)\b"""
    )
    private val BENGALI_WAKE_MARKERS = listOf("জারভিস", "জারভিক্স", "জারভিছ")

    fun matches(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return WAKE_REGEX.containsMatchIn(trimmed) || BENGALI_WAKE_MARKERS.any { trimmed.contains(it) }
    }
}

/**
 * Zero-bloat on-device wake-word detector using Android's [SpeechRecognizer] partial results.
 * Runs only on the main looper as required by Android SpeechRecognizer APIs.
 */
class AndroidKeywordWakeWordEngine(
    private val context: Context,
    private val localeTag: String = "en-IN"
) : WakeWordEngine {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var onDetectedCallback: ((String) -> Unit)? = null
    private var isRunning = false
    private var isPaused = false
    private var lastTriggerMs = 0L

    override fun isAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    } catch (_: Exception) {
        false
    }

    override fun start(onDetected: (String) -> Unit) {
        mainHandler.post {
            onDetectedCallback = onDetected
            isRunning = true
            isPaused = false
            beginListenLoop()
        }
    }

    override fun pause() {
        mainHandler.post {
            isPaused = true
            destroyRecognizer()
        }
    }

    override fun resume() {
        mainHandler.post {
            if (!isRunning) return@post
            isPaused = false
            beginListenLoop()
        }
    }

    override fun stop() {
        mainHandler.post {
            isRunning = false
            isPaused = false
            onDetectedCallback = null
            destroyRecognizer()
        }
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun scheduleRestart(delayMs: Long = 500L) {
        mainHandler.removeCallbacks(restartRunnable)
        if (isRunning && !isPaused) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private val restartRunnable = Runnable {
        if (isRunning && !isPaused) {
            beginListenLoop()
        }
    }

    private fun beginListenLoop() {
        if (!isRunning || isPaused || !isAvailable()) return
        destroyRecognizer()
        try {
            val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onError(error: Int) {
                    val delay = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1200L
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            isRunning = false
                            return
                        }
                        else -> 450L
                    }
                    scheduleRestart(delay)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    inspectBundle(partialResults)
                }

                override fun onResults(results: Bundle?) {
                    inspectBundle(results)
                    scheduleRestart(350L)
                }
            })
            recognizer = sr
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            sr.startListening(intent)
        } catch (_: Exception) {
            scheduleRestart(1500L)
        }
    }

    private fun inspectBundle(bundle: Bundle?) {
        if (!isRunning || isPaused) return
        val candidates = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        val matched = candidates.firstOrNull { WakeWordMatcher.matches(it) } ?: return
        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < COOLDOWN_MS) return
        lastTriggerMs = now
        isPaused = true
        destroyRecognizer()
        onDetectedCallback?.invoke(matched)
    }

    companion object {
        private const val COOLDOWN_MS = 2500L
    }
}
