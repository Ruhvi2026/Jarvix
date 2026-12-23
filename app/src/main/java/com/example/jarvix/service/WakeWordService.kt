package com.example.jarvix.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.jarvix.MainActivity
import com.example.jarvix.R
import com.example.jarvix.device.audio.AssistantEarconPlayer
import com.example.jarvix.device.audio.CallStateMonitor
import com.example.jarvix.device.wake.AndroidKeywordWakeWordEngine
import com.example.jarvix.device.wake.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android 14/15 compliant foreground service (type="microphone") listening for "JarviX" / "Jarvis".
 * Automatically pauses microphone capture during any active or ringing cellular/VoIP call.
 */
class WakeWordService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var callStateMonitor: CallStateMonitor
    private lateinit var wakeEngine: WakeWordEngine
    private val earconPlayer = AssistantEarconPlayer()
    private var manuallyPaused = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        callStateMonitor = CallStateMonitor(this).also { it.start() }
        wakeEngine = AndroidKeywordWakeWordEngine(this)

        serviceScope.launch {
            callStateMonitor.isCallActiveFlow.collect { inCall ->
                if (inCall) {
                    wakeEngine.pause()
                    updateNotification("Paused during active call")
                } else if (!manuallyPaused) {
                    wakeEngine.resume()
                    updateNotification("Listening for \"JarviX\" / \"Jarvis\"...")
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isRunningInForeground = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                if (!isRunningInForeground) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                manuallyPaused = !manuallyPaused
                if (manuallyPaused) {
                    wakeEngine.pause()
                    updateNotification("Wake word paused")
                } else if (!callStateMonitor.isCallActive()) {
                    wakeEngine.resume()
                    updateNotification("Listening for \"JarviX\" / \"Jarvis\"...")
                }
                return START_STICKY
            }
            ACTION_PAUSE_FOR_SESSION -> {
                if (!isRunningInForeground) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                wakeEngine.pause()
                return START_STICKY
            }
            ACTION_RESUME_AFTER_SESSION -> {
                if (!isRunningInForeground) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!manuallyPaused && !callStateMonitor.isCallActive()) {
                    wakeEngine.resume()
                }
                return START_STICKY
            }
        }

        val hasMic = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            isRunningInForeground = false
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification("Listening for \"JarviX\" / \"Jarvis\"...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isRunningInForeground = true

        wakeEngine.start(
            onWakeChime = {
                if (!callStateMonitor.isCallActive() && !manuallyPaused) {
                    earconPlayer.playWakeChime()
                }
            },
            onCommandCaptured = { trailingCommand ->
                if (callStateMonitor.isCallActive() || manuallyPaused) return@start
                val launchIntent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    if (trailingCommand.isNotBlank()) {
                        putExtra(JarvixTileService.EXTRA_INITIAL_COMMAND, trailingCommand)
                    } else {
                        putExtra(JarvixTileService.EXTRA_START_VOICE, true)
                    }
                }
                try {
                    startActivity(launchIntent)
                } catch (_: Exception) {
                }
            }
        )

        return START_STICKY
    }

    override fun onDestroy() {
        isRunningInForeground = false
        wakeEngine.stop()
        callStateMonitor.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "JarviX Wake Word",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Hands-free listening for the JarviX wake word"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, WakeWordService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pauseIntent = Intent(this, WakeWordService::class.java).apply { action = ACTION_TOGGLE_PAUSE }
        val pausePi = PendingIntent.getService(
            this, 2, pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("JarviX Hands-Free")
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(0, if (manuallyPaused) "Resume" else "Pause", pausePi)
            .addAction(0, "Stop", stopPi)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "jarvix_wake_word"
        const val NOTIFICATION_ID = 4101
        const val ACTION_STOP = "com.example.jarvix.action.STOP_WAKE"
        const val ACTION_TOGGLE_PAUSE = "com.example.jarvix.action.TOGGLE_WAKE_PAUSE"
        const val ACTION_PAUSE_FOR_SESSION = "com.example.jarvix.action.PAUSE_FOR_SESSION"
        const val ACTION_RESUME_AFTER_SESSION = "com.example.jarvix.action.RESUME_AFTER_SESSION"

        @Volatile
        var isRunningInForeground: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            isRunningInForeground = false
            context.stopService(Intent(context, WakeWordService::class.java))
        }

        fun pauseForActiveSession(context: Context) {
            if (!isRunningInForeground) return
            val intent = Intent(context, WakeWordService::class.java).apply { action = ACTION_PAUSE_FOR_SESSION }
            try { context.startService(intent) } catch (_: Exception) {}
        }

        fun resumeAfterActiveSession(context: Context) {
            if (!isRunningInForeground) return
            val intent = Intent(context, WakeWordService::class.java).apply { action = ACTION_RESUME_AFTER_SESSION }
            try { context.startService(intent) } catch (_: Exception) {}
        }
    }
}
