package com.example.jarvix.device.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors both cellular telephony state and VoIP audio mode (WhatsApp, Telegram, Meet, Zoom)
 * so JarviX strictly suppresses wake-word listening, STT capture, follow-up mic, and TTS replies
 * while the phone is ringing or in an active call.
 */
class CallStateMonitor(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    @Volatile
    private var telephonyInCall: Boolean = false

    @Volatile
    private var audioModeInCall: Boolean = false

    private val _isCallActiveFlow = MutableStateFlow(false)
    val isCallActiveFlow: StateFlow<Boolean> = _isCallActiveFlow.asStateFlow()

    private var telephonyCallback: Any? = null
    private var modeChangedListener: Any? = null

    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null

    private var started = false

    fun isCallActive(): Boolean {
        val liveAudioMode = try {
            audioManager?.mode ?: AudioManager.MODE_NORMAL
        } catch (_: Exception) {
            AudioManager.MODE_NORMAL
        }
        val audioActive = liveAudioMode == AudioManager.MODE_IN_CALL ||
            liveAudioMode == AudioManager.MODE_IN_COMMUNICATION ||
            liveAudioMode == AudioManager.MODE_RINGTONE
        return telephonyInCall || audioModeInCall || audioActive
    }

    private fun refreshState() {
        val active = telephonyInCall || audioModeInCall
        if (_isCallActiveFlow.value != active) {
            _isCallActiveFlow.value = active
        }
    }

    fun start() {
        if (started) return
        started = true
        // Seed initial AudioManager mode
        try {
            val mode = audioManager?.mode ?: AudioManager.MODE_NORMAL
            audioModeInCall = mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_IN_COMMUNICATION ||
                mode == AudioManager.MODE_RINGTONE
        } catch (_: Exception) {
        }

        // Listen for VoIP & call AudioManager mode transitions (API 31+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && audioManager != null) {
            try {
                val listener = AudioManager.OnModeChangedListener { mode ->
                    audioModeInCall = mode == AudioManager.MODE_IN_CALL ||
                        mode == AudioManager.MODE_IN_COMMUNICATION ||
                        mode == AudioManager.MODE_RINGTONE
                    refreshState()
                }
                audioManager.addOnModeChangedListener(appContext.mainExecutor, listener)
                modeChangedListener = listener
            } catch (_: Exception) {
            }
        }

        // Listen for cellular call state (requires READ_PHONE_STATE)
        val hasPhoneState = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPhoneState && telephonyManager != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                        override fun onCallStateChanged(state: Int) {
                            telephonyInCall = state != TelephonyManager.CALL_STATE_IDLE
                            refreshState()
                        }
                    }
                    telephonyManager.registerTelephonyCallback(appContext.mainExecutor, cb)
                    telephonyCallback = cb
                } else {
                    @Suppress("DEPRECATION")
                    val listener = object : PhoneStateListener() {
                        @Deprecated("Deprecated in Java")
                        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                            telephonyInCall = state != TelephonyManager.CALL_STATE_IDLE
                            refreshState()
                        }
                    }
                    @Suppress("DEPRECATION")
                    telephonyManager.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                    legacyPhoneStateListener = listener
                }
            } catch (_: Exception) {
            }
        }
        refreshState()
    }

    fun stop() {
        if (!started) return
        started = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (modeChangedListener as? AudioManager.OnModeChangedListener)?.let {
                try { audioManager?.removeOnModeChangedListener(it) } catch (_: Exception) {}
            }
            (telephonyCallback as? TelephonyCallback)?.let {
                try { telephonyManager?.unregisterTelephonyCallback(it) } catch (_: Exception) {}
            }
        } else {
            @Suppress("DEPRECATION")
            legacyPhoneStateListener?.let {
                try { telephonyManager?.listen(it, PhoneStateListener.LISTEN_NONE) } catch (_: Exception) {}
            }
        }
        modeChangedListener = null
        telephonyCallback = null
        legacyPhoneStateListener = null
    }
}
