package com.example.jarvix.device.audio

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/**
 * Plays crisp, audible earcon chimes ("ting") for Alexa-style UX cues:
 * wake detected, follow-up window closed, and Brief Mode instant-action confirmations.
 * Uses STREAM_MUSIC so the chime stays clearly audible even when Notification volume is muted/low.
 * Reuses a single ToneGenerator and main Looper Handler instead of spawning raw Threads per chime.
 */
class AssistantEarconPlayer {

    @Volatile
    private var toneGenerator: ToneGenerator? = null

    private val mainHandler by lazy {
        try {
            Handler(Looper.getMainLooper())
        } catch (_: Exception) {
            null
        }
    }

    private val stopToneRunnable = Runnable {
        try {
            toneGenerator?.stopTone()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    private fun getOrCreateToneGenerator(volume: Int): ToneGenerator? {
        return try {
            toneGenerator ?: ToneGenerator(AudioManager.STREAM_MUSIC, volume).also {
                toneGenerator = it
            }
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    private fun playTone(toneType: Int, durationMs: Int, volume: Int = 85) {
        try {
            val tg = getOrCreateToneGenerator(volume) ?: return
            tg.startTone(toneType, durationMs)
            mainHandler?.removeCallbacks(stopToneRunnable)
            mainHandler?.postDelayed(stopToneRunnable, durationMs.toLong() + 50L)
        } catch (_: Exception) {
        }
    }

    /** Crisp high-pitch "ting" sound immediately when "Jarvis" / "JarviX" is detected. */
    fun playWakeChime() = playTone(ToneGenerator.TONE_PROP_ACK, 150, volume = 95)

    fun playBriefDoneChime() = playTone(ToneGenerator.TONE_PROP_BEEP, 100, volume = 80)

    fun playFollowUpEndChime() = playTone(ToneGenerator.TONE_PROP_BEEP2, 90, volume = 65)

    @Synchronized
    fun release() {
        mainHandler?.removeCallbacks(stopToneRunnable)
        try {
            toneGenerator?.stopTone()
            toneGenerator?.release()
        } catch (_: Exception) {
        } finally {
            toneGenerator = null
        }
    }
}
