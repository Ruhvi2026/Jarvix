package com.example.jarvix.device.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Handles Android AudioFocus ducking during TTS playback.
 * Ducks background media (e.g. Spotify, YouTube) during speech output
 * and releases audio focus when playback stops or is interrupted.
 */
class AudioFocusHelper(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    @Volatile
    private var focusRequest: AudioFocusRequest? = null

    @Synchronized
    fun requestDuckFocus(onFocusLost: () -> Unit = {}): Boolean {
        val am = audioManager ?: return false
        try {
            val listener = AudioManager.OnAudioFocusChangeListener { focusChange ->
                when (focusChange) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        onFocusLost()
                    }
                }
            }
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(listener)
                .build()

            val result = am.requestAudioFocus(request)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusRequest = request
                return true
            }
        } catch (_: Exception) {
        }
        return false
    }

    @Synchronized
    fun abandonFocus() {
        val am = audioManager ?: return
        val req = focusRequest ?: return
        try {
            am.abandonAudioFocusRequest(req)
        } catch (_: Exception) {
        } finally {
            focusRequest = null
        }
    }
}
