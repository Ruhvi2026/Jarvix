package com.example.jarvix.device.wake

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.jarvix.device.audio.AudioCaptureManager
import com.example.jarvix.device.audio.AudioFrameConsumer
import com.example.jarvix.device.audio.SileroVadDetector
import com.example.jarvix.device.audio.VadDetector
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.Closeable

/**
 * Pluggable wake-word detector interface so the app can run the zero-bloat Android
 * SpeechRecognizer keyword loop today and swap in Sherpa-ONNX / openWakeWord ONNX later.
 */
interface WakeWordEngine {
    fun isAvailable(): Boolean
    /**
     * @param onWakeChime Fired immediately (0ms) when "Jarvis"/"JarviX" is heard so the user gets
     * instant audible feedback ("ting") while the trailing command finishes capturing.
     * @param onCommandCaptured Fired once the user finishes their utterance with any trailing command
     * spoken after the wake word (empty string if user only said "Jarvis").
     */
    fun start(
        onWakeChime: () -> Unit = {},
        onCommandCaptured: (trailingCommand: String) -> Unit
    )
    fun pause()
    fun resume()
    fun stop()
    fun release() {}
}

/**
 * Pluggable acoustic keyword spotter hook (e.g., Sherpa-ONNX / openWakeWord ONNX).
 */
interface KeywordSpotterEngine : Closeable {
    /**
     * Feeds a 16kHz PCM frame and returns true immediately if the wake keyword fires.
     */
    fun feedPcmFrame(frame: ShortArray): Boolean

    /**
     * Resets internal detector state.
     */
    fun reset()

    override fun close() {}
}

/**
 * Matches "JarviX" / "Jarvis" (English or Bengali) and extracts any trailing instruction
 * spoken in the same breath (e.g. "hey jarvis open blinkit" -> "open blinkit").
 */
object WakeWordMatcher {
    private val WAKE_REGEX = Regex(
        """(?i)(?:hey\s+|hi\s+|ok\s+|okay\s+)?\b(jarvix|jarvis|jarvish|jarves|jarviks)\b"""
    )
    private val BENGALI_WAKE_MARKERS = listOf("জারভিস", "জারভিক্স", "জারভিছ")

    fun matches(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return WAKE_REGEX.containsMatchIn(trimmed) || BENGALI_WAKE_MARKERS.any { trimmed.contains(it) }
    }

    /**
     * Returns everything spoken AFTER the wake word, trimmed of leading punctuation/conjunctions.
     * Returns "" if the utterance contained only the wake word itself.
     */
    fun extractTrailingCommand(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val enMatch = WAKE_REGEX.find(trimmed)
        if (enMatch != null) {
            return trimmed.substring(enMatch.range.last + 1)
                .trim()
                .trimStart(',', '.', '!', '?', '-', ':')
                .trim()
        }
        for (marker in BENGALI_WAKE_MARKERS) {
            val idx = trimmed.indexOf(marker)
            if (idx >= 0) {
                return trimmed.substring(idx + marker.length)
                    .trim()
                    .trimStart(',', '.', '!', '?', '-', ':', '।')
                    .trim()
            }
        }
        return ""
    }
}

/**
 * Zero-bloat on-device wake-word detector using Android's [SpeechRecognizer] partial results.
 * When "Jarvis"/"JarviX" is detected in partial speech:
 * 1. Immediately plays the "ting" chime callback (`onWakeChime`).
 * 2. Keeps the SAME SpeechRecognizer alive until `onResults` (or a short safety timeout)
 *    so commands spoken continuously right after "Hey Jarvis..." are NEVER dropped!
 */
class AndroidKeywordWakeWordEngine(
    private val context: Context,
    private val localeTag: String = "en-IN"
) : WakeWordEngine {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var onWakeChimeCallback: (() -> Unit)? = null
    private var onCommandCapturedCallback: ((String) -> Unit)? = null
    private var isRunning = false
    private var isPaused = false
    private var wakeTriggeredForCurrentUtterance = false
    private var latestWakeTranscript = ""
    private var lastTriggerMs = 0L

    private val flushCapturedRunnable = Runnable {
        if (wakeTriggeredForCurrentUtterance) {
            val trailing = WakeWordMatcher.extractTrailingCommand(latestWakeTranscript)
            finishTriggeredUtterance(trailing)
        }
    }

    override fun isAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    } catch (_: Exception) {
        false
    }

    override fun start(onWakeChime: () -> Unit, onCommandCaptured: (String) -> Unit) {
        mainHandler.post {
            onWakeChimeCallback = onWakeChime
            onCommandCapturedCallback = onCommandCaptured
            isRunning = true
            isPaused = false
            beginListenLoop()
        }
    }

    override fun pause() {
        mainHandler.post {
            isPaused = true
            mainHandler.removeCallbacks(flushCapturedRunnable)
            mainHandler.removeCallbacks(restartRunnable)
            wakeTriggeredForCurrentUtterance = false
            latestWakeTranscript = ""
            destroyRecognizer()
        }
    }

    override fun resume() {
        mainHandler.post {
            if (!isRunning) return@post
            isPaused = false
            wakeTriggeredForCurrentUtterance = false
            latestWakeTranscript = ""
            beginListenLoop()
        }
    }

    override fun stop() {
        mainHandler.post {
            isRunning = false
            isPaused = false
            mainHandler.removeCallbacks(flushCapturedRunnable)
            mainHandler.removeCallbacks(restartRunnable)
            onWakeChimeCallback = null
            onCommandCapturedCallback = null
            wakeTriggeredForCurrentUtterance = false
            latestWakeTranscript = ""
            destroyRecognizer()
        }
    }

    override fun release() {
        stop()
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun scheduleRestart(delayMs: Long = 400L) {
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

    private fun finishTriggeredUtterance(trailingCommand: String) {
        mainHandler.removeCallbacks(flushCapturedRunnable)
        wakeTriggeredForCurrentUtterance = false
        latestWakeTranscript = ""
        lastTriggerMs = System.currentTimeMillis()
        isPaused = true
        destroyRecognizer()
        onCommandCapturedCallback?.invoke(trailingCommand)
    }

    private fun beginListenLoop() {
        if (!isRunning || isPaused || !isAvailable()) return
        destroyRecognizer()
        wakeTriggeredForCurrentUtterance = false
        latestWakeTranscript = ""
        try {
            val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    if (wakeTriggeredForCurrentUtterance) {
                        // Give Android 450ms to emit final onResults before flushing partial text
                        mainHandler.removeCallbacks(flushCapturedRunnable)
                        mainHandler.postDelayed(flushCapturedRunnable, 450L)
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onError(error: Int) {
                    if (wakeTriggeredForCurrentUtterance) {
                        val trailing = WakeWordMatcher.extractTrailingCommand(latestWakeTranscript)
                        finishTriggeredUtterance(trailing)
                        return
                    }
                    val delay = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1000L
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            isRunning = false
                            return
                        }
                        else -> 400L
                    }
                    scheduleRestart(delay)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    handlePartial(partialResults)
                }

                override fun onResults(results: Bundle?) {
                    handleFinal(results)
                }
            })
            recognizer = sr
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            }
            sr.startListening(intent)
        } catch (_: Exception) {
            scheduleRestart(1200L)
        }
    }

    private fun handlePartial(bundle: Bundle?) {
        if (!isRunning || isPaused) return
        val candidates = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        val best = candidates.firstOrNull { WakeWordMatcher.matches(it) }
        if (wakeTriggeredForCurrentUtterance) {
            // Update captured transcript as user keeps speaking their command!
            val updated = best ?: candidates.firstOrNull().orEmpty()
            if (updated.length >= latestWakeTranscript.length) {
                latestWakeTranscript = updated
            }
            mainHandler.removeCallbacks(flushCapturedRunnable)
            mainHandler.postDelayed(flushCapturedRunnable, TRAILING_SILENCE_FLUSH_MS)
            return
        }

        val matched = best ?: return
        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < COOLDOWN_MS) return

        // Instant "ting" feedback while keeping recognizer alive for trailing command!
        wakeTriggeredForCurrentUtterance = true
        latestWakeTranscript = matched
        onWakeChimeCallback?.invoke()
        mainHandler.removeCallbacks(flushCapturedRunnable)
        mainHandler.postDelayed(flushCapturedRunnable, TRAILING_SILENCE_FLUSH_MS)
    }

    private fun handleFinal(bundle: Bundle?) {
        if (!isRunning || isPaused) return
        val candidates = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        val matched = candidates.firstOrNull { WakeWordMatcher.matches(it) }
        if (wakeTriggeredForCurrentUtterance || matched != null) {
            val fullText = matched ?: latestWakeTranscript.ifBlank { candidates.firstOrNull().orEmpty() }
            if (!wakeTriggeredForCurrentUtterance) {
                onWakeChimeCallback?.invoke()
            }
            val trailing = WakeWordMatcher.extractTrailingCommand(fullText)
            finishTriggeredUtterance(trailing)
        } else {
            scheduleRestart(350L)
        }
    }

    companion object {
        private const val COOLDOWN_MS = 2000L
        private const val TRAILING_SILENCE_FLUSH_MS = 2400L
    }
}

/**
 * Acoustic WakeWordEngine powered by 16kHz PCM streaming from [AudioCaptureManager],
 * [VadDetector] speech gating, and pluggable [KeywordSpotterEngine].
 *
 * Respects pause(), resume(), and stop() deterministically to prevent audio capture collisions.
 */
class VadGatedWakeWordEngine @JvmOverloads constructor(
    private val context: Context? = null,
    private val audioCaptureManager: AudioCaptureManager = AudioCaptureManager(context),
    private val vadDetector: VadDetector = SileroVadDetector(context),
    private val keywordSpotter: KeywordSpotterEngine? = context?.let { OpenWakeWordSpotter(it).takeIf { s -> s.isReady() } },
    private val sttFallbackEngine: WakeWordEngine? = context?.let { AndroidKeywordWakeWordEngine(it) },
    private val cooldownMs: Long = 2000L,
    private val silenceThresholdFrames: Int = 25, // 25 frames * 32ms = 800ms
    private val maxCaptureMs: Long = 6000L,
    private val speechOnsetFramesRequired: Int = 3,
    private val sttWindowTimeoutMs: Long = 4500L,
    private val isMediaActiveProvider: () -> Boolean = {
        try {
            (context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.isMusicActive == true
        } catch (_: Throwable) {
            false
        }
    },
    private val voiceMatchProfileStore: VoiceMatchProfileStore? = context?.let { VoiceMatchProfileStore(it) },
    private val voiceMatchThreshold: Float = VoiceMatchMatcher.DEFAULT_SIMILARITY_THRESHOLD,
    private val verifyDispatcher: CoroutineDispatcher = Dispatchers.Default
) : WakeWordEngine, AudioFrameConsumer {

    private val mainHandler = try {
        Handler(Looper.getMainLooper())
    } catch (_: Throwable) {
        null
    }

    @Volatile
    private var voiceMatchEnabledSnapshot: Boolean = false
    @Volatile
    private var voiceMatchEmbeddingSnapshot: FloatArray? = null
    private var engineScope: CoroutineScope? = null

    @Volatile
    private var isRunningState = false
    @Volatile
    private var isPausedState = false
    @Volatile
    private var isCapturingState = false
    @Volatile
    private var isSttWindowActiveState = false
    @Volatile
    private var isVerifyingVoiceMatch = false

    val isRunning: Boolean get() = isRunningState
    val isPaused: Boolean get() = isPausedState
    val isCapturing: Boolean get() = isCapturingState
    val isSttWindowActive: Boolean get() = isSttWindowActiveState

    private var onWakeChimeCallback: (() -> Unit)? = null
    private var onCommandCapturedCallback: ((String) -> Unit)? = null

    private var lastTriggerMs = 0L
    private var captureStartMs = 0L
    private var consecutiveSilenceFrames = 0
    private var consecutiveSpeechOnsetFrames = 0

    internal fun setVoiceMatchSnapshotForTest(enabled: Boolean, embedding: FloatArray?) {
        voiceMatchEnabledSnapshot = enabled
        voiceMatchEmbeddingSnapshot = embedding
    }

    private fun startVoiceMatchSnapshotCollector() {
        val store = voiceMatchProfileStore ?: return
        engineScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + verifyDispatcher)
        engineScope = scope
        scope.launch {
            store.isEnabledFlow.collect { enabled ->
                voiceMatchEnabledSnapshot = enabled
            }
        }
        scope.launch {
            store.embeddingFlow.collect { emb ->
                voiceMatchEmbeddingSnapshot = emb
            }
        }
    }

    private fun verifyVoiceMatchAndTrigger(preRollPcm: ShortArray, enrolled: FloatArray) {
        val scope = engineScope ?: CoroutineScope(SupervisorJob() + verifyDispatcher).also { engineScope = it }
        scope.launch {
            val matched = try {
                val candidate = VoiceMatchMatcher.extractEmbedding(preRollPcm)
                VoiceMatchMatcher.cosineSimilarity(enrolled, candidate) >= voiceMatchThreshold
            } catch (_: Throwable) {
                true
            }
            var chimeCb: (() -> Unit)? = null
            synchronized(this@VadGatedWakeWordEngine) {
                isVerifyingVoiceMatch = false
                if (!isRunningState || isPausedState) return@synchronized
                if (matched) {
                    val now = System.currentTimeMillis()
                    lastTriggerMs = now
                    isCapturingState = true
                    captureStartMs = now
                    consecutiveSilenceFrames = 0
                    chimeCb = onWakeChimeCallback
                } else {
                    keywordSpotter?.reset()
                }
            }
            chimeCb?.invoke()
        }
    }

    private val sttWindowTimeoutRunnable = Runnable {
        finishSttWindowWithoutWake()
    }

    override fun isAvailable(): Boolean {
        if (context != null && !audioCaptureManager.hasRecordAudioPermission()) {
            return false
        }
        return true
    }

    @Synchronized
    override fun start(
        onWakeChime: () -> Unit,
        onCommandCaptured: (trailingCommand: String) -> Unit
    ) {
        onWakeChimeCallback = onWakeChime
        onCommandCapturedCallback = onCommandCaptured
        isRunningState = true
        isPausedState = false
        resetInternalState()
        startVoiceMatchSnapshotCollector()

        if (audioCaptureManager.hasRecordAudioPermission()) {
            audioCaptureManager.registerFrameConsumer(this)
            val started = audioCaptureManager.start()
            if (!started && context != null && keywordSpotter == null && sttFallbackEngine != null) {
                // Fallback directly to STT only if hardware AudioRecord cannot start on device
                sttFallbackEngine.start(onWakeChime, onCommandCaptured)
            }
        } else if (context != null && keywordSpotter == null && sttFallbackEngine != null) {
            sttFallbackEngine.start(onWakeChime, onCommandCaptured)
        }
    }

    @Synchronized
    override fun pause() {
        isPausedState = true
        isCapturingState = false
        isSttWindowActiveState = false
        consecutiveSilenceFrames = 0
        consecutiveSpeechOnsetFrames = 0
        mainHandler?.removeCallbacks(sttWindowTimeoutRunnable)
        audioCaptureManager.unregisterFrameConsumer(this)
        audioCaptureManager.stop()
        keywordSpotter?.reset()
        vadDetector.resetState()
        sttFallbackEngine?.pause()
    }

    @Synchronized
    override fun resume() {
        if (!isRunningState) return
        isPausedState = false
        isCapturingState = false
        isSttWindowActiveState = false
        consecutiveSilenceFrames = 0
        consecutiveSpeechOnsetFrames = 0
        mainHandler?.removeCallbacks(sttWindowTimeoutRunnable)
        sttFallbackEngine?.pause()
        keywordSpotter?.reset()
        vadDetector.resetState()
        audioCaptureManager.registerFrameConsumer(this)
        audioCaptureManager.start()
    }

    @Synchronized
    override fun stop() {
        isRunningState = false
        isPausedState = false
        isCapturingState = false
        isSttWindowActiveState = false
        isVerifyingVoiceMatch = false
        consecutiveSilenceFrames = 0
        consecutiveSpeechOnsetFrames = 0
        mainHandler?.removeCallbacks(sttWindowTimeoutRunnable)
        engineScope?.cancel()
        engineScope = null
        audioCaptureManager.unregisterFrameConsumer(this)
        audioCaptureManager.stop()
        keywordSpotter?.reset()
        vadDetector.resetState()
        sttFallbackEngine?.stop()
        onWakeChimeCallback = null
        onCommandCapturedCallback = null
    }

    @Synchronized
    override fun release() {
        stop()
        try { vadDetector.close() } catch (_: Throwable) {}
        try { keywordSpotter?.close() } catch (_: Throwable) {}
        try { sttFallbackEngine?.release() } catch (_: Throwable) {}
    }

    @Synchronized
    private fun finishSttWindowWithoutWake() {
        if (!isSttWindowActiveState) return
        isSttWindowActiveState = false
        sttFallbackEngine?.pause()
        if (isRunningState && !isPausedState) {
            consecutiveSpeechOnsetFrames = 0
            vadDetector.resetState()
            audioCaptureManager.registerFrameConsumer(this)
            audioCaptureManager.start()
        }
    }

    @Synchronized
    private fun handOffToSttWindowOnSpeechOnset() {
        val fallback = sttFallbackEngine ?: return
        val chimeCb = onWakeChimeCallback ?: {}
        val cmdCb = onCommandCapturedCallback ?: return
        isSttWindowActiveState = true
        consecutiveSpeechOnsetFrames = 0
        audioCaptureManager.unregisterFrameConsumer(this)
        audioCaptureManager.stop()
        vadDetector.resetState()
        mainHandler?.removeCallbacks(sttWindowTimeoutRunnable)
        mainHandler?.postDelayed(sttWindowTimeoutRunnable, sttWindowTimeoutMs)

        fallback.start(
            onWakeChime = {
                mainHandler?.removeCallbacks(sttWindowTimeoutRunnable)
                chimeCb()
            },
            onCommandCaptured = { trailing ->
                mainHandler?.removeCallbacks(sttWindowTimeoutRunnable)
                synchronized(this@VadGatedWakeWordEngine) {
                    isSttWindowActiveState = false
                    isPausedState = true
                }
                cmdCb(trailing)
            }
        )
    }

    @Synchronized
    override fun onAudioFrame(pcmFrame: ShortArray) {
        if (!isRunningState || isPausedState || isSttWindowActiveState) return

        val now = System.currentTimeMillis()

        if (isCapturingState) {
            val prob = vadDetector.isSpeech(pcmFrame)
            if (prob < 0.35f) {
                consecutiveSilenceFrames++
            } else {
                consecutiveSilenceFrames = 0
            }

            val elapsed = now - captureStartMs
            if (consecutiveSilenceFrames >= silenceThresholdFrames || elapsed >= maxCaptureMs) {
                isCapturingState = false
                consecutiveSilenceFrames = 0
                lastTriggerMs = System.currentTimeMillis()
                keywordSpotter?.reset()
                vadDetector.resetState()

                val cb = onCommandCapturedCallback
                // Release AudioRecord before downstream chat/assistant STT claims the mic
                isPausedState = true
                audioCaptureManager.unregisterFrameConsumer(this)
                audioCaptureManager.stop()
                cb?.invoke("")
            }
            return
        }

        if (now - lastTriggerMs < cooldownMs) {
            return
        }

        if (keywordSpotter != null) {
            if (isVerifyingVoiceMatch) return
            if (keywordSpotter.feedPcmFrame(pcmFrame)) {
                val vmEnabled = voiceMatchEnabledSnapshot
                val enrolled = voiceMatchEmbeddingSnapshot
                if (vmEnabled && enrolled != null) {
                    val preRollPcm = audioCaptureManager.ringBuffer.snapshotLastSamples(VOICE_MATCH_WINDOW_SAMPLES)
                    if (preRollPcm.isNotEmpty()) {
                        isVerifyingVoiceMatch = true
                        verifyVoiceMatchAndTrigger(preRollPcm, enrolled)
                        return
                    }
                }
                lastTriggerMs = now
                isCapturingState = true
                captureStartMs = now
                consecutiveSilenceFrames = 0
                onWakeChimeCallback?.invoke()
            }
        } else if (sttFallbackEngine != null) {
            // Never hand off to SpeechRecognizer while Facebook/YouTube/media is actively playing,
            // preventing Android AudioFocus interruptions and false video pauses.
            if (isMediaActiveProvider()) {
                consecutiveSpeechOnsetFrames = 0
                return
            }
            // Keep mic silent on Silero/Energy VAD until consecutive speech frames occur,
            // avoiding 400ms continuous SpeechRecognizer polling beeps and battery drain.
            if (vadDetector.isSpeech(pcmFrame) >= 0.5f) {
                consecutiveSpeechOnsetFrames++
                if (consecutiveSpeechOnsetFrames >= speechOnsetFramesRequired) {
                    lastTriggerMs = now
                    handOffToSttWindowOnSpeechOnset()
                }
            } else {
                consecutiveSpeechOnsetFrames = 0
            }
        } else {
            if (vadDetector.isSpeech(pcmFrame) >= 0.5f) {
                lastTriggerMs = now
                isCapturingState = true
                captureStartMs = now
                consecutiveSilenceFrames = 0
                onWakeChimeCallback?.invoke()
            }
        }
    }

    private fun resetInternalState() {
        isCapturingState = false
        isSttWindowActiveState = false
        isVerifyingVoiceMatch = false
        consecutiveSilenceFrames = 0
        consecutiveSpeechOnsetFrames = 0
        lastTriggerMs = 0L
        captureStartMs = 0L
        mainHandler?.removeCallbacks(sttWindowTimeoutRunnable)
        keywordSpotter?.reset()
        vadDetector.resetState()
    }

    companion object {
        private const val VOICE_MATCH_WINDOW_SAMPLES = 24_000
    }
}

enum class WakeWordEngineMode(val key: String, val label: String) {
    LEGACY_SPEECH_RECOGNIZER("legacy_speech_recognizer", "SpeechRecognizer (Legacy)"),
    VAD_ACOUSTIC("vad_acoustic", "ONNX Silero VAD + Acoustic");

    companion object {
        fun fromKey(key: String?): WakeWordEngineMode {
            return entries.firstOrNull { it.key == key } ?: VAD_ACOUSTIC
        }
    }
}

fun createWakeWordEngine(context: Context, modeKey: String): WakeWordEngine {
    return when (WakeWordEngineMode.fromKey(modeKey)) {
        WakeWordEngineMode.VAD_ACOUSTIC -> VadGatedWakeWordEngine(context)
        WakeWordEngineMode.LEGACY_SPEECH_RECOGNIZER -> AndroidKeywordWakeWordEngine(context)
    }
}
