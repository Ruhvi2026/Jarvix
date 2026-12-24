package com.example.jarvix.service

import android.Manifest
import android.app.ActivityManager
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
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.jarvix.MainActivity
import com.example.jarvix.R
import com.example.jarvix.data.datastore.SystemMemoryDataStore
import com.example.jarvix.device.audio.AssistantEarconPlayer
import com.example.jarvix.device.audio.CallStateMonitor
import com.example.jarvix.device.wake.WakeWordEngine
import com.example.jarvix.device.wake.WakeWordEngineMode
import com.example.jarvix.device.wake.createWakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android 14/15 compliant foreground service (type="microphone") listening for "JarviX" / "Jarvis".
 * Supports toggling between legacy SpeechRecognizer loop and Silero VAD + Acoustic WakeWordEngine.
 * Automatically pauses microphone capture during any active or ringing cellular/VoIP call.
 */
class WakeWordService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val systemMemoryDataStore by lazy { SystemMemoryDataStore(this) }
    private lateinit var callStateMonitor: CallStateMonitor
    private lateinit var wakeEngine: WakeWordEngine
    private val earconPlayer = AssistantEarconPlayer()
    private var manuallyPaused = false
    private var currentEngineModeKey: String = WakeWordEngineMode.LEGACY_SPEECH_RECOGNIZER.key
    private var isListeningStarted = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        callStateMonitor = CallStateMonitor(this).also { it.start() }
        wakeEngine = createWakeWordEngine(this, currentEngineModeKey)

        serviceScope.launch {
            systemMemoryDataStore.wakeWordEngineModeFlow.collect { newModeKey ->
                if (newModeKey != currentEngineModeKey) {
                    currentEngineModeKey = newModeKey
                    rebindWakeEngine()
                }
            }
        }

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
        val wasAlreadyForeground = isRunningInForeground
        if (!wasAlreadyForeground) {
            ensureStartedForeground("Starting JarviX Hands-Free...")
        }

        when (intent?.action) {
            ACTION_STOP -> {
                cancelTriggerNotification()
                isRunningInForeground = false
                isListeningStarted = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                if (!wasAlreadyForeground) {
                    isRunningInForeground = false
                    isListeningStarted = false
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
                if (!wasAlreadyForeground) {
                    isRunningInForeground = false
                    isListeningStarted = false
                    stopSelf()
                    return START_NOT_STICKY
                }
                wakeEngine.pause()
                return START_STICKY
            }
            ACTION_RESUME_AFTER_SESSION -> {
                if (!wasAlreadyForeground) {
                    isRunningInForeground = false
                    isListeningStarted = false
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
            isListeningStarted = false
            stopSelf()
            return START_NOT_STICKY
        }

        updateNotification("Listening for \"JarviX\" / \"Jarvis\"...")
        if (!isListeningStarted) {
            isListeningStarted = true
            startWakeEngineListening()
        }

        return START_STICKY
    }

    private fun rebindWakeEngine() {
        wakeEngine.release()
        wakeEngine = createWakeWordEngine(this, currentEngineModeKey)
        if (isListeningStarted && !manuallyPaused && !callStateMonitor.isCallActive()) {
            startWakeEngineListening()
        }
    }

    private fun startWakeEngineListening() {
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

                var launched = false
                if (canLaunchActivityDirectly()) {
                    try {
                        startActivity(launchIntent)
                        launched = true
                    } catch (_: Exception) {
                        launched = false
                    }
                }
                if (!launched) {
                    postTriggerNotification(launchIntent, trailingCommand)
                }
            }
        )
    }

    override fun onDestroy() {
        isRunningInForeground = false
        isListeningStarted = false
        cancelTriggerNotification()
        wakeEngine.release()
        callStateMonitor.stop()
        earconPlayer.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureStartedForeground(contentText: String = "Starting JarviX Hands-Free...") {
        if (isRunningInForeground) return
        val notification = buildNotification(contentText)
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
    }

    private fun canLaunchActivityDirectly(): Boolean {
        if (Settings.canDrawOverlays(this)) return true
        val appProcessInfo = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(appProcessInfo)
        return appProcessInfo.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun postTriggerNotification(launchIntent: Intent, trailingCommand: String) {
        val launchPi = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (trailingCommand.isNotBlank()) {
            "\"$trailingCommand\""
        } else {
            "Tap to open JarviX"
        }

        val nm = getSystemService(NotificationManager::class.java)
        val builder = NotificationCompat.Builder(this, TRIGGER_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("JarviX heard you")
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(launchPi)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || nm?.canUseFullScreenIntent() == true) {
            builder.setFullScreenIntent(launchPi, true)
        }

        nm?.notify(TRIGGER_NOTIFICATION_ID, builder.build())
    }

    private fun cancelTriggerNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.cancel(TRIGGER_NOTIFICATION_ID)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val wakeChannel = NotificationChannel(
                CHANNEL_ID,
                "JarviX Wake Word",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Hands-free listening for the JarviX wake word"
            }

            val triggerChannel = NotificationChannel(
                TRIGGER_CHANNEL_ID,
                "JarviX Wake Trigger",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when JarviX wake word is triggered"
            }

            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(wakeChannel)
            nm?.createNotificationChannel(triggerChannel)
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
        const val TRIGGER_CHANNEL_ID = "jarvix_wake_trigger"
        const val TRIGGER_NOTIFICATION_ID = 4102
        const val ACTION_STOP = "com.example.jarvix.action.STOP_WAKE"
        const val ACTION_TOGGLE_PAUSE = "com.example.jarvix.action.TOGGLE_WAKE_PAUSE"
        const val ACTION_PAUSE_FOR_SESSION = "com.example.jarvix.action.PAUSE_FOR_SESSION"
        const val ACTION_RESUME_AFTER_SESSION = "com.example.jarvix.action.RESUME_AFTER_SESSION"

        @Volatile
        var isRunningInForeground: Boolean = false
            private set

        fun start(context: Context) {
            val hasMic = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasMic) return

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
