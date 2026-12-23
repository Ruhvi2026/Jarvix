package com.example.jarvix.device.audio

import android.media.AudioManager
import android.media.ToneGenerator

/**
 * Plays subtle earcon chimes for Alexa-style UX cues (wake detected, follow-up open/close,
 * and Brief Mode instant-action confirmations).
 */
class AssistantEarconPlayer {
    private fun playTone(toneType: Int, durationMs: Int) {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45)
            tg.startTone(toneType, durationMs)
            // Release safely after tone finishes on a lightweight daemon thread
            Thread {
                try {
                    Thread.sleep(durationMs + 80L)
                } catch (_: InterruptedException) {
                } finally {
                    try { tg.release() } catch (_: Exception) {}
                }
            }.apply { isDaemon = true; start() }
        } catch (_: Exception) {
        }
    }

    fun playWakeChime() = playTone(ToneGenerator.TONE_PROP_BEEP, 120)
    fun playBriefDoneChime() = playTone(ToneGenerator.TONE_PROP_ACK, 90)
    fun playFollowUpEndChime() = playTone(ToneGenerator.TONE_PROP_BEEP2, 80)
}
