package com.example.jarvix.domain.model

/**
 * Data hierarchy representing real UI, system, communication, and search actions.
 */
sealed interface UIAction {
    val target: UiTarget? get() = null

    data class Tap(
        override val target: UiTarget,
        val x: Float? = null,
        val y: Float? = null
    ) : UIAction

    data class LongPress(
        override val target: UiTarget,
        val x: Float? = null,
        val y: Float? = null,
        val durationMs: Long = 1000L
    ) : UIAction

    data class InputText(
        val text: String,
        override val target: UiTarget,
        val submit: Boolean = false
    ) : UIAction

    data class Swipe(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val durationMs: Long = 300L
    ) : UIAction

    data class Scroll(
        val forward: Boolean,
        override val target: UiTarget? = null
    ) : UIAction

    data object PressBack : UIAction

    data class LaunchTarget(
        val packageName: String
    ) : UIAction

    // --- Universal Assistant Native Actions ---
    data object TakeScreenshot : UIAction

    data class SystemGlobal(val action: String) : UIAction // "home", "recents", "notifications", "quick_settings", "lock"

    data class ToggleFlashlight(val enabled: Boolean) : UIAction

    data class AdjustVolume(val direction: String, val stream: String = "media") : UIAction // "up", "down", "mute", "max"

    data class SetAlarm(val hour: Int, val minute: Int, val label: String? = null) : UIAction

    data class SetTimer(val seconds: Int, val label: String? = null) : UIAction

    data class OpenSettingsPanel(val panel: String) : UIAction // "wifi", "internet", "bluetooth", "sound", "display"

    data class PlaceCall(
        val contactOrNumber: String,
        val simHint: String? = null,
        val callApp: String? = null, // null = SIM/PSTN, "whatsapp", "whatsapp_business", "telegram", "meet"
        val isVideoCall: Boolean = false
    ) : UIAction

    data class SendSms(val contactOrNumber: String, val message: String) : UIAction

    data class SendWhatsAppMessage(val contact: String, val message: String) : UIAction

    data class OpenMapsNavigation(val destination: String) : UIAction

    data class SearchInApp(val appNameOrPackage: String, val query: String) : UIAction

    data class PlayMedia(val query: String, val appNameOrPackage: String? = null) : UIAction

    data class InAppWebSearch(val query: String) : UIAction

    data object ReadActiveScreen : UIAction

    // --- Closed-Loop Phone-Use Agent Actions ---
    data class TapNormalized(
        val xNorm: Int,
        val yNorm: Int
    ) : UIAction

    data class GuideHighlight(
        override val target: UiTarget? = null,
        val xNorm: Int? = null,
        val yNorm: Int? = null,
        val label: String
    ) : UIAction

    data class HandoverUser(
        val reasonType: String,
        val message: String
    ) : UIAction

    data class RequestScreenshot(
        val reason: String
    ) : UIAction

    // --- Research & Cross-App Comparison Actions ---
    data class OpenWebUrl(
        val url: String
    ) : UIAction

    data class RecordFinding(
        val title: String,
        val variantOrTiming: String? = null,
        val priceInr: Double? = null,
        val itemsSubtotalInr: Double? = null,
        val feesBreakdown: String? = null,
        val extraNote: String? = null,
        val available: Boolean = true,
        val doneSubtask: Boolean = true
    ) : UIAction

    data class OldCartFound(
        val summary: String
    ) : UIAction

    data class LoginWall(
        val canTryGuest: Boolean = true,
        val message: String
    ) : UIAction
}
