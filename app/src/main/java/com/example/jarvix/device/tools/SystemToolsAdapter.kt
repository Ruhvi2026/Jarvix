package com.example.jarvix.device.tools

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import com.example.jarvix.device.app.AppResolver
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import java.net.URLEncoder

/**
 * Native Android system/hardware tool executions (no root/Shizuku required):
 * - Flashlight / Torch toggle
 * - Media / Ring / Alarm volume control
 * - Alarms & Timers
 * - System Settings Panels (Wi-Fi, Internet, Bluetooth, Sound, Display)
 * - Google Maps Navigation
 * - Direct in-app search intents (YouTube, Google App, Chrome, ChatGPT)
 */
class SystemToolsAdapter(private val context: Context) {

    fun toggleFlashlight(enable: Boolean): Pair<ActionResult, String> {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facingBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && facingBack
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE) to "No flashlight available on this device."

            cm.setTorchMode(cameraId, enable)
            val msg = if (enable) "Flashlight turned ON." else "Flashlight turned OFF."
            ActionResult(ExecutionState.COMPLETED) to msg
        } catch (e: Exception) {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED) to "Failed to toggle flashlight: ${e.message}"
        }
    }

    fun adjustVolume(direction: String, stream: String = "media"): Pair<ActionResult, String> {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val streamType = when (stream.lowercase()) {
                "ring", "ringer" -> AudioManager.STREAM_RING
                "alarm" -> AudioManager.STREAM_ALARM
                "call", "voice" -> AudioManager.STREAM_VOICE_CALL
                else -> AudioManager.STREAM_MUSIC
            }
            when (direction.lowercase()) {
                "up", "increase", "louder" -> {
                    am.adjustStreamVolume(streamType, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    ActionResult(ExecutionState.COMPLETED) to "Increased $stream volume."
                }
                "down", "decrease", "quieter", "lower" -> {
                    am.adjustStreamVolume(streamType, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    ActionResult(ExecutionState.COMPLETED) to "Decreased $stream volume."
                }
                "mute", "silent" -> {
                    am.adjustStreamVolume(streamType, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    ActionResult(ExecutionState.COMPLETED) to "Muted $stream volume."
                }
                "unmute" -> {
                    am.adjustStreamVolume(streamType, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    ActionResult(ExecutionState.COMPLETED) to "Unmuted $stream volume."
                }
                "max", "full" -> {
                    val maxVol = am.getStreamMaxVolume(streamType)
                    am.setStreamVolume(streamType, maxVol, AudioManager.FLAG_SHOW_UI)
                    ActionResult(ExecutionState.COMPLETED) to "Set $stream volume to max."
                }
                else -> ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND) to "Unknown volume direction: $direction"
            }
        } catch (e: Exception) {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED) to "Failed to adjust volume: ${e.message}"
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String?): Pair<ActionResult, String> {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            val timeStr = String.format("%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
            ActionResult(ExecutionState.COMPLETED) to "Alarm set for $timeStr${if (!label.isNullOrBlank()) " ($label)" else ""}."
        } catch (e: Exception) {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED) to "Could not set alarm: ${e.message}"
        }
    }

    fun setTimer(seconds: Int, label: String?): Pair<ActionResult, String> {
        return try {
            val safeSeconds = seconds.coerceAtLeast(1)
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, safeSeconds)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ActionResult(ExecutionState.COMPLETED) to "Timer set for ${safeSeconds}s${if (!label.isNullOrBlank()) " ($label)" else ""}."
        } catch (e: Exception) {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED) to "Could not set timer: ${e.message}"
        }
    }

    fun openSettingsPanel(panel: String): Pair<ActionResult, String> {
        return try {
            val action = when (panel.lowercase()) {
                "wifi", "wi-fi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
                "internet", "data", "mobile data" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "sound", "volume" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
                "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionResult(ExecutionState.COMPLETED) to "Opened $panel settings."
        } catch (e: Exception) {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED) to "Failed to open $panel settings: ${e.message}"
        }
    }

    fun openMapsNavigation(destination: String): Pair<ActionResult, String> {
        return try {
            val encoded = Uri.encode(destination)
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded")).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                ActionResult(ExecutionState.COMPLETED) to "Starting navigation to $destination."
            } else {
                val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(geoIntent)
                ActionResult(ExecutionState.COMPLETED) to "Opened map search for $destination."
            }
        } catch (e: Exception) {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED) to "Could not open maps navigation: ${e.message}"
        }
    }

    /**
     * Launches a specific app (YouTube, Google, Chrome, ChatGPT, etc.) and immediately runs a search/query when supported.
     * Returns (result, message, needsAccessibilityFollowUp).
     */
    fun launchAppWithSearch(
        appNameOrPackage: String,
        query: String,
        appResolver: AppResolver
    ): Triple<ActionResult, String, String?> {
        val lower = appNameOrPackage.lowercase().trim()
        val encoded = URLEncoder.encode(query, "UTF-8")

        // 1. YouTube direct search results URL intent (fast & reliable!)
        if (lower.contains("youtube") || lower == "com.google.android.youtube" || lower.contains("ইউটিউব")) {
            val ytIntent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(ytIntent)
                Triple(ActionResult(ExecutionState.COMPLETED), "Opened YouTube search for '$query'.", "com.google.android.youtube")
            } catch (_: Exception) {
                val webYt = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(webYt)
                    Triple(ActionResult(ExecutionState.COMPLETED), "Opened YouTube results for '$query'.", "com.google.android.youtube")
                } catch (e: Exception) {
                    Triple(ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED), "Failed to search YouTube: ${e.message}", null)
                }
            }
        }

        // 2. Chrome explicit search URL
        if (lower.contains("chrome") || lower == "com.android.chrome" || lower.contains("ক্রোম")) {
            val chromeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encoded")).apply {
                setPackage("com.android.chrome")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(chromeIntent)
                Triple(ActionResult(ExecutionState.COMPLETED), "Searching '$query' in Chrome.", "com.android.chrome")
            } catch (_: Exception) {
                val fallbackBrowser = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encoded")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(fallbackBrowser)
                    Triple(ActionResult(ExecutionState.COMPLETED), "Opened browser search for '$query'.", null)
                } catch (e: Exception) {
                    Triple(ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED), "Could not open Chrome: ${e.message}", null)
                }
            }
        }

        // 3. Google App search intent
        if (lower == "google" || lower.contains("google app") || lower.contains("গুগল")) {
            val googleIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                setPackage("com.google.android.googlequicksearchbox")
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(googleIntent)
                Triple(ActionResult(ExecutionState.COMPLETED), "Searching '$query' in Google.", "com.google.android.googlequicksearchbox")
            } catch (_: Exception) {
                val webFallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encoded")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(webFallback)
                    Triple(ActionResult(ExecutionState.COMPLETED), "Opened Google search for '$query'.", null)
                } catch (e: Exception) {
                    Triple(ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED), "Could not search Google: ${e.message}", null)
                }
            }
        }

        // 4. ChatGPT app (launch & indicate Accessibility input follow-up)
        if (lower.contains("chatgpt") || lower.contains("chat gpt") || lower == "com.openai.chatgpt" || lower.contains("চ্যাটজিপিটি")) {
            val pkg = appResolver.resolvePackageName("com.openai.chatgpt")
                ?: appResolver.resolvePackageName("ChatGPT")
            if (pkg != null) {
                val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (launch != null) {
                    context.startActivity(launch)
                    return Triple(ActionResult(ExecutionState.COMPLETED), "Opened ChatGPT to search '$query'.", pkg)
                }
            }
            // Fallback to ChatGPT web URL if app not installed
            return try {
                val webChat = Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/?q=$encoded")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(webChat)
                Triple(ActionResult(ExecutionState.COMPLETED), "ChatGPT app not installed; opened chatgpt.com with '$query'.", null)
            } catch (e: Exception) {
                Triple(ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED), "Could not open ChatGPT: ${e.message}", null)
            }
        }

        // 5. Generic app search fallback
        val pkg = appResolver.resolvePackageName(appNameOrPackage)
        if (pkg != null) {
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launch != null) {
                context.startActivity(launch)
                return Triple(ActionResult(ExecutionState.COMPLETED), "Opened $pkg for searching '$query'.", pkg)
            }
        }
        return Triple(
            ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND),
            "Could not find app '$appNameOrPackage' to search.",
            null
        )
    }

    /**
     * Plays media directly using Android's [android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH]
     * against an explicit app, the user's configured default music app, or YouTube / YouTube Music fallback.
     * Returns (result, message, followUpPackageIfSearchOnly).
     */
    fun playMedia(
        query: String,
        preferredAppOrPackage: String?,
        defaultMusicPackage: String?,
        appResolver: AppResolver
    ): Triple<ActionResult, String, String?> {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return Triple(
                ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND),
                "No song or media name provided.",
                null
            )
        }

        val explicitPkg = preferredAppOrPackage
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { appResolver.resolvePackageName(it) ?: it }

        val configuredPkg = defaultMusicPackage
            ?.trim()
            ?.takeIf { it.isNotBlank() && it != "auto" }

        val candidates = listOfNotNull(
            explicitPkg,
            configuredPkg,
            "com.google.android.youtube",
            "com.google.android.apps.youtube.music",
            "com.spotify.music"
        ).distinct()

        for (pkg in candidates) {
            if (!isPackageInstalled(pkg)) continue
            val playIntent = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage(pkg)
                putExtra(SearchManager.QUERY, cleanQuery)
                putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (playIntent.resolveActivity(context.packageManager) != null) {
                try {
                    context.startActivity(playIntent)
                    val label = getAppLabel(pkg)
                    return Triple(
                        ActionResult(ExecutionState.COMPLETED),
                        "Playing '$cleanQuery' in $label.",
                        null
                    )
                } catch (_: Exception) {
                }
            }
        }

        // Generic system media-play fallback (lets Android pick any installed player)
        val genericPlay = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(SearchManager.QUERY, cleanQuery)
            putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (genericPlay.resolveActivity(context.packageManager) != null) {
            try {
                context.startActivity(genericPlay)
                return Triple(
                    ActionResult(ExecutionState.COMPLETED),
                    "Playing '$cleanQuery'.",
                    null
                )
            } catch (_: Exception) {
            }
        }

        // Final fallback: open YouTube search and signal AIOrchestrator to tap the first video result
        val targetFallback = explicitPkg ?: configuredPkg ?: "youtube"
        val (searchRes, searchMsg, followUpPkg) = launchAppWithSearch(targetFallback, cleanQuery, appResolver)
        return Triple(searchRes, searchMsg, followUpPkg ?: "com.google.android.youtube")
    }

    private fun isPackageInstalled(packageName: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun getAppLabel(packageName: String): String {
        return try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            packageName.substringAfterLast('.')
        }
    }
}
