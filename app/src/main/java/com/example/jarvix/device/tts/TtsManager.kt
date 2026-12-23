package com.example.jarvix.device.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.jarvix.device.audio.AudioFocusHelper
import com.example.jarvix.device.audio.CallStateMonitor
import java.util.Locale
import java.util.UUID

/**
 * Bilingual Android Text-to-Speech manager supporting English, Bengali (bn-IN / bn-BD), and Hindi.
 * Strictly suppresses output during active cellular/VoIP calls via [callStateMonitor].
 * Requests transient audio ducking focus via [audioFocusHelper] before speech output.
 * Triggers [onDone] callbacks so confirmation and 3-second follow-up modes can seamlessly re-open the mic.
 */
class TtsManager(
    context: Context,
    private val callStateMonitor: CallStateMonitor? = null,
    private val audioFocusHelper: AudioFocusHelper = AudioFocusHelper(context)
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = TextToSpeech(appContext, this)

    @Volatile
    private var isInitialized: Boolean = false

    @Volatile
    private var pendingOnDone: (() -> Unit)? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isInitialized = true
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    audioFocusHelper.abandonFocus()
                    val cb = pendingOnDone
                    pendingOnDone = null
                    cb?.invoke()
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    audioFocusHelper.abandonFocus()
                    pendingOnDone = null
                }
            })
        }
    }

    fun speak(text: String, localeTag: String = "en-IN", onDone: (() -> Unit)? = null) {
        if (callStateMonitor?.isCallActive() == true) {
            stop()
            return
        }
        val engine = tts ?: return
        if (!isInitialized) {
            onDone?.invoke()
            return
        }
        val cleanText = stripMarkdownForSpeech(text)
        if (cleanText.isBlank()) {
            onDone?.invoke()
            return
        }
        audioFocusHelper.requestDuckFocus { stop() }
        val hasBengali = cleanText.any { it in '\u0980'..'\u09FF' }
        val resolvedLocale = when {
            hasBengali && localeTag.startsWith("bn") -> Locale.forLanguageTag(localeTag)
            hasBengali -> Locale.forLanguageTag("bn-IN")
            else -> Locale.forLanguageTag(localeTag)
        }
        try {
            val langResult = engine.setLanguage(resolvedLocale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.forLanguageTag("en-IN"))
            }
            pendingOnDone = onDone
            val utteranceId = UUID.randomUUID().toString()
            engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        } catch (_: Exception) {
            audioFocusHelper.abandonFocus()
            pendingOnDone = null
            onDone?.invoke()
        }
    }

    fun stop() {
        audioFocusHelper.abandonFocus()
        pendingOnDone = null
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
    }

    fun release() {
        stop()
        audioFocusHelper.abandonFocus()
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        isInitialized = false
    }

    companion object {
        internal fun stripMarkdownForSpeech(text: String): String {
            return text
                .replace(Regex("```[\\s\\S]*?```"), " ")
                .replace(Regex("[*_`#>]"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(800)
        }
    }
}
