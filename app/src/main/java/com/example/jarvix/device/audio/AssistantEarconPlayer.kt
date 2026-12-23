package com.example.jarvix.device.audio

import android.media.AudioManager
import android.media.ToneGenerator

/**
 * Plays crisp, audible earcon chimes ("ting") for Alexa-style UX cues:
 * wake detected, follow-up window closed, and Brief Mode instant-action confirmations.
 * Uses STREAM_MUSIC so the chime stays clearly audible even when Notification volume is muted/low.
 */
class AssistantEarconPlayer {
    private fun playTone(toneType: Int, durationMs: Int, volume: Int = 85) {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, volume)
            tg.startTone(toneType, durationMs)
            Thread {
                try {
                    Thread.sleep(durationMs + 100L)
                } catch (_: InterruptedException) {
                } finally {
                    try { tg.release() } catch (_: Exception) {}
                }
            }.apply { isDaemon = true; start() }
        } catch (_: Exception) {
        }
    }

    /** Crisp high-pitch "ting" sound immediately when "Jarvis" / "JarviX" is detected. */
    fun playWakeChime() = playTone(ToneGenerator.TONE_PROP_ACK, 150, volume = 95)

    fun playBriefDoneChime() = playTone(ToneGenerator.TONE_PROP_BEEP, 100, volume = 80)

    fun playFollowUpEndChime() = playTone(ToneGenerator.TONE_PROP_BEEP2, 90, volume = 65)
}
