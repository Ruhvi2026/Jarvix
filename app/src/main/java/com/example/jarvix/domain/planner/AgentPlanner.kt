package com.example.jarvix.domain.planner

import com.example.jarvix.device.app.AppResolver
import com.example.jarvix.domain.autonomy.RiskLevel
import com.example.jarvix.domain.intent.NegationDetector
import com.example.jarvix.domain.intent.VoiceCommandNormalizer
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiTarget
import com.example.jarvix.domain.model.VerificationResult
import com.example.jarvix.domain.tools.LocalWeatherHelper
import java.util.Locale

enum class StepTargetHint {
    YOUTUBE_SEARCH_BUTTON,
    GENERIC_SEARCH_BUTTON,
    SEARCH_INPUT_FIELD,
    FIRST_VIDEO_RESULT,
    CAMERA_PHOTO_MODE,
    CAMERA_SHUTTER_BUTTON,
    CAMERA_VIDEO_MODE,
    CAMERA_RECORD_BUTTON
}

sealed interface Precondition {
    val description: String

    data class ScreenElementPresent(
        val target: UiTarget,
        override val description: String = "Target element '${target.text ?: target.contentDescription ?: target.viewIdResourceName ?: "element"}' must be visible"
    ) : Precondition

    data class AppInstalled(
        val packageName: String,
        override val description: String = "App package '$packageName' must be installed"
    ) : Precondition

    data class ScreenStable(
        val timeoutMs: Long = 1000L,
        override val description: String = "Screen layout must be stable"
    ) : Precondition

    data object None : Precondition {
        override val description: String = "No precondition required"
    }

    fun evaluate(screenObs: ScreenObservation? = null): Boolean {
        return when (this) {
            is None -> true
            is ScreenStable -> screenObs == null || screenObs.errorCode != ErrorCode.OBSERVATION_UNAVAILABLE
            is AppInstalled -> packageName.isNotBlank()
            is ScreenElementPresent -> {
                if (screenObs == null) return false
                val labels = target.allCandidateLabels()
                val targetId = target.viewIdResourceName
                screenObs.elements.any { elem ->
                    elem.isVisible && elem.isEnabled && (
                        labels.any { label ->
                            elem.text?.contains(label, ignoreCase = true) == true ||
                                elem.contentDescription?.contains(label, ignoreCase = true) == true
                        } ||
                            (targetId != null && elem.viewIdResourceName?.contains(targetId, ignoreCase = true) == true)
                        )
                }
            }
        }
    }
}

sealed interface Postcondition {
    val description: String

    data class ScreenChanged(override val description: String = "Screen layout or contents should change") : Postcondition
    data class AppForeground(val packageName: String, override val description: String = "App '$packageName' should be in foreground") : Postcondition
    data class TextAppeared(val expectedText: String, override val description: String = "Text '$expectedText' should appear on screen") : Postcondition
    data object ActionResultCompleted : Postcondition { override val description: String = "Action execution result must be COMPLETED" }
    data object None : Postcondition { override val description: String = "No postcondition required" }

    fun evaluate(
        preObs: ScreenObservation? = null,
        postObs: ScreenObservation? = null,
        actionResult: ActionResult? = null
    ): VerificationResult {
        return when (this) {
            is None -> VerificationResult(verified = true, reason = "No postcondition required")
            is ActionResultCompleted -> {
                if (actionResult?.status == ExecutionState.COMPLETED) {
                    VerificationResult(verified = true, reason = "Action completed successfully")
                } else {
                    VerificationResult(false, "Action execution status: ${actionResult?.status}, errorCode: ${actionResult?.errorCode}")
                }
            }
            is ScreenChanged -> {
                if (preObs == null || postObs == null) {
                    VerificationResult(false, "Screen observation unavailable for change verification")
                } else {
                    val changed = preObs.computeFingerprint() != postObs.computeFingerprint() ||
                        preObs.elements.size != postObs.elements.size ||
                        preObs.packageName != postObs.packageName
                    if (changed) VerificationResult(true, "Screen state changed successfully")
                    else VerificationResult(false, "Screen state did not change after action execution")
                }
            }
            is AppForeground -> {
                if (postObs?.errorCode == ErrorCode.OBSERVATION_UNAVAILABLE) {
                    VerificationResult(false, "Post-observation unavailable while verifying '$packageName'")
                } else if (postObs?.packageName != null) {
                    if (postObs.packageName == packageName) VerificationResult(true, "App '$packageName' is in foreground")
                    else VerificationResult(false, "Expected foreground package '$packageName' but was '${postObs.packageName}'")
                } else if (actionResult?.status == ExecutionState.COMPLETED) {
                    VerificationResult(true, "App '$packageName' launched")
                } else {
                    VerificationResult(false, "Expected foreground package '$packageName' but was '${postObs?.packageName}'")
                }
            }
            is TextAppeared -> {
                if (postObs == null) {
                    VerificationResult(false, "Post-observation screen data null")
                } else {
                    val found = postObs.elements.any { elem ->
                        elem.text?.contains(expectedText, ignoreCase = true) == true ||
                            elem.contentDescription?.contains(expectedText, ignoreCase = true) == true
                    }
                    if (found) VerificationResult(true, "Expected text '$expectedText' found on screen")
                    else VerificationResult(false, "Expected text '$expectedText' not found on screen")
                }
            }
        }
    }
}

data class PlanStep(
    val stepId: Int,
    val description: String,
    val action: UIAction,
    val riskLevel: RiskLevel = RiskLevel.LOW,
    val precondition: Precondition = Precondition.None,
    val postcondition: Postcondition = Postcondition.ActionResultCompleted,
    val requiresUserApproval: Boolean = false,
    val isOptional: Boolean = false,
    val targetHint: StepTargetHint? = null,
    val settleDelayMs: Long = 0L
)

data class ExecutionPlan(
    val taskPrompt: String,
    val steps: List<PlanStep>,
    val overallRisk: RiskLevel = RiskLevel.LOW,
    val isExecutable: Boolean = true,
    val invalidReason: String? = null
)

interface AgentPlanner {
    fun createPlan(
        taskPrompt: String,
        screenObservation: ScreenObservation? = null,
        appResolver: AppResolver? = null
    ): ExecutionPlan
}

/**
 * Deterministic planner supporting:
 * - Universal Android Assistant commands: screenshot, home/lock/notifications, flashlight,
 *   volume, alarm, timer, settings panels, calls (w/ SIM hint), SMS, WhatsApp, maps navigation, read screen
 * - Dual Search rule:
 *   - No app mentioned ("search Nehru's birthday") -> InAppWebSearch (uses configurable default engine)
 *   - App mentioned ("search X on Google/Chrome/ChatGPT/YouTube") -> SearchInApp / multi-step YouTube workflow
 * - Compound multi-step workflows (YouTube search/play, Camera photo/video, Open X and search Y)
 */
class DefaultAgentPlanner(
    private val supportsPhoneAutomation: Boolean = true
) : AgentPlanner {

    override fun createPlan(
        taskPrompt: String,
        screenObservation: ScreenObservation?,
        appResolver: AppResolver?
    ): ExecutionPlan {
        val cleanTask = VoiceCommandNormalizer.normalizeForCommand(stripPolitePrefix(taskPrompt.trim()))
        val lowerTask = cleanTask.lowercase(Locale.ROOT)

        if (cleanTask.isEmpty()) return invalidPlan(taskPrompt, "Task prompt is empty")
        if (NegationDetector.isNegated(lowerTask)) {
            return invalidPlan(taskPrompt, "NEEDS_CLARIFICATION: Negated command ('$cleanTask') will not be executed")
        }

        // 1. Compound / multi-step workflows first
        val segments = splitCompoundSegments(cleanTask)
        if (segments.size > 1) {
            val compoundSteps = buildCompoundPlan(segments, screenObservation, appResolver)
            if (compoundSteps != null && compoundSteps.isNotEmpty()) {
                if (!supportsPhoneAutomation && compoundSteps.any { it.action is UIAction.TakeScreenshot || it.action is UIAction.ReadActiveScreen }) {
                    return invalidPlan(taskPrompt, "STANDARD_EDITION_UNSUPPORTED: Screen reading and screenshots require Jarvis Power edition.")
                }
                return ExecutionPlan(taskPrompt, compoundSteps, compoundSteps.maxOf { it.riskLevel }, true)
            }
        }

        // 2. Universal native assistant commands (single-step fast paths)
        buildUniversalAssistantStep(cleanTask, appResolver)?.let { step ->
            if (!supportsPhoneAutomation && (step.action is UIAction.TakeScreenshot || step.action is UIAction.ReadActiveScreen)) {
                return invalidPlan(taskPrompt, "STANDARD_EDITION_UNSUPPORTED: Screen reading and screenshots require Jarvis Power edition.")
            }
            return ExecutionPlan(taskPrompt, listOf(step), step.riskLevel, true)
        }

        // 3. Standalone Camera photo/video commands
        buildStandaloneCameraPlan(cleanTask, appResolver)?.let { steps ->
            return ExecutionPlan(taskPrompt, steps, steps.maxOf { it.riskLevel }, true)
        }

        // 4. Generic single-step UI/app commands
        val singleStep = buildSingleStep(cleanTask, 1, screenObservation, appResolver, isFollowingAppLaunch = false)
            ?: return invalidPlan(taskPrompt, "TARGET_NOT_FOUND: Could not map '$cleanTask' to a validated device action")

        return ExecutionPlan(taskPrompt, listOf(singleStep), singleStep.riskLevel, true)
    }

    private fun buildUniversalAssistantStep(cleanTask: String, appResolver: AppResolver?): PlanStep? {
        val lower = cleanTask.lowercase(Locale.ROOT)

        // Screenshot
        if (lower.contains("screenshot") || lower.contains("capture screen") || cleanTask.contains("স্ক্রিনশট")) {
            return PlanStep(
                stepId = 1,
                description = "Take a screenshot",
                action = UIAction.TakeScreenshot,
                riskLevel = RiskLevel.LOW,
                postcondition = Postcondition.ActionResultCompleted
            )
        }

        // System global actions
        when {
            lower == "home" || lower == "go home" || cleanTask.contains("হোমে যাও") ->
                return PlanStep(1, "Go to Home screen", UIAction.SystemGlobal("home"))
            lower == "recents" || lower == "recent apps" ->
                return PlanStep(1, "Open Recent apps", UIAction.SystemGlobal("recents"))
            lower.contains("show notifications") || lower.contains("open notifications") || lower == "notifications" || cleanTask.contains("নোটিফিকেশন দেখাও") ->
                return PlanStep(1, "Open Notifications shade", UIAction.SystemGlobal("notifications"))
            lower.contains("quick settings") ->
                return PlanStep(1, "Open Quick Settings", UIAction.SystemGlobal("quick_settings"))
            lower == "lock screen" || lower == "lock phone" || lower == "lock device" || cleanTask.contains("লক করো") ->
                return PlanStep(1, "Lock screen", UIAction.SystemGlobal("lock"), RiskLevel.MEDIUM)
        }

        // Read active screen
        if (lower.contains("read screen") || lower.contains("read my screen") ||
            lower.contains("what is on my screen") || lower.contains("what's on my screen") ||
            cleanTask.contains("স্ক্রিনে কী আছে") || cleanTask.contains("পড়ে শোনাও") || cleanTask.contains("পড়ে শোনাও")
        ) {
            return PlanStep(1, "Read active screen text", UIAction.ReadActiveScreen)
        }

        // Flashlight / Torch
        if (lower.contains("flashlight") || lower.contains("torch") || cleanTask.contains("টর্চ") || cleanTask.contains("ফ্ল্যাশলাইট")) {
            val turnOff = lower.contains("off") || lower.contains("disable") || lower.contains("close") ||
                cleanTask.contains("বন্ধ") || cleanTask.contains("নিভাও")
            return PlanStep(1, if (turnOff) "Turn flashlight OFF" else "Turn flashlight ON", UIAction.ToggleFlashlight(!turnOff))
        }

        // Volume / Mute
        if (lower.contains("volume") || lower == "mute" || lower == "unmute" || cleanTask.contains("ভলিউম") || cleanTask.contains("মিউট")) {
            val dir = when {
                lower.contains("unmute") -> "unmute"
                lower.contains("mute") || lower.contains("silent") || cleanTask.contains("মিউট") -> "mute"
                lower.contains("max") || lower.contains("full") -> "max"
                lower.contains("down") || lower.contains("lower") || lower.contains("decrease") || cleanTask.contains("কমাও") -> "down"
                else -> "up"
            }
            val stream = when {
                lower.contains("ring") -> "ring"
                lower.contains("alarm") -> "alarm"
                else -> "media"
            }
            return PlanStep(1, "Adjust $stream volume ($dir)", UIAction.AdjustVolume(dir, stream))
        }

        // Alarm
        if (lower.contains("alarm") || lower.contains("wake me up") || cleanTask.contains("অ্যালার্ম")) {
            val (hour, minute) = parseTimeFromText(lower) ?: return null
            return PlanStep(
                stepId = 1,
                description = "Set alarm for ${"%02d:%02d".format(hour, minute)}",
                action = UIAction.SetAlarm(hour, minute)
            )
        }

        // Timer
        if (lower.contains("timer") || cleanTask.contains("টাইমার")) {
            val seconds = parseDurationSeconds(lower) ?: 60
            return PlanStep(1, "Set timer for ${seconds}s", UIAction.SetTimer(seconds))
        }

        // Connectivity Settings Panels
        if ((lower.contains("wifi") || lower.contains("wi-fi") || lower.contains("bluetooth") || lower.contains("mobile data")) &&
            (lower.startsWith("turn ") || lower.startsWith("open ") || lower.startsWith("toggle ") || lower.startsWith("switch ") || cleanTask.contains("চালু") || cleanTask.contains("বন্ধ"))
        ) {
            val panel = when {
                lower.contains("bluetooth") -> "bluetooth"
                lower.contains("mobile data") -> "internet"
                else -> "wifi"
            }
            return PlanStep(1, "Open $panel settings panel", UIAction.OpenSettingsPanel(panel))
        }

        // Phone / VoIP / Video Call (e.g. "call baba", "call Shreya jio", "call baba on whatsapp", "video call mom on telegram")
        if (lower.startsWith("call ") || lower.startsWith("dial ") || lower.startsWith("ring ") ||
            lower.startsWith("video call ") || lower.startsWith("whatsapp call ") ||
            lower.startsWith("telegram call ") || lower.startsWith("whatsapp video call ") ||
            lower.startsWith("telegram video call ") || lower.startsWith("make a call to ") ||
            lower.startsWith("make a video call to ") ||
            cleanTask.endsWith("কল করো") || cleanTask.endsWith("কল দাও") || cleanTask.endsWith("ফোন করো") ||
            cleanTask.contains("ভিডিও কল")
        ) {
            val isVideo = lower.contains("video call") || cleanTask.contains("ভিডিও কল")
            var explicitApp: String? = when {
                lower.startsWith("whatsapp ") -> "whatsapp"
                lower.startsWith("telegram ") -> "telegram"
                else -> null
            }
            var rawTarget = when {
                lower.startsWith("whatsapp video call ") -> cleanTask.substring(20).trim()
                lower.startsWith("telegram video call ") -> cleanTask.substring(20).trim()
                lower.startsWith("whatsapp call ") -> cleanTask.substring(14).trim()
                lower.startsWith("telegram call ") -> cleanTask.substring(14).trim()
                lower.startsWith("make a video call to ") -> cleanTask.substring(21).trim()
                lower.startsWith("make a call to ") -> cleanTask.substring(15).trim()
                lower.startsWith("video call ") -> cleanTask.substring(11).trim()
                lower.startsWith("call ") -> cleanTask.substring(5).trim()
                lower.startsWith("dial ") -> cleanTask.substring(5).trim()
                lower.startsWith("ring ") -> cleanTask.substring(5).trim()
                else -> cleanTask
                    .removeSuffix("ভিডিও কল করো").removeSuffix("ভিডিও কল দাও")
                    .removeSuffix("কল করো").removeSuffix("কল দাও").removeSuffix("ফোন করো")
                    .replace("হোয়াটসঅ্যাপে", "").replace("হোয়াটসঅ্যাপে", "")
                    .replace("টেলিগ্রামে", "")
                    .trim().removeSuffix("কে").trim()
            }
            // Extract trailing app ("on whatsapp", "on whatsapp business", "on telegram", "on meet")
            val appSuffixMatch = CALL_APP_REGEX.find(rawTarget)
            if (appSuffixMatch != null) {
                val appTok = appSuffixMatch.groupValues[1].lowercase(Locale.ROOT).trim()
                explicitApp = when {
                    appTok.contains("business") -> "whatsapp_business"
                    appTok.contains("whatsapp") || appTok.contains("হোয়াটসঅ্যাপ") || appTok.contains("হোয়াটসঅ্যাপ") -> "whatsapp"
                    appTok.contains("telegram") || appTok.contains("টেলিগ্রাম") -> "telegram"
                    appTok.contains("meet") -> "meet"
                    else -> appTok
                }
                rawTarget = rawTarget.removeRange(appSuffixMatch.range).trim()
            } else if (cleanTask.contains("হোয়াটসঅ্যাপ") || cleanTask.contains("হোয়াটসঅ্যাপ")) {
                explicitApp = "whatsapp"
            } else if (cleanTask.contains("টেলিগ্রাম")) {
                explicitApp = "telegram"
            }
            rawTarget = rawTarget.removeSuffix("video").removeSuffix("to").trim()
            val (contact, simHint) = parseContactAndSim(rawTarget)
            if (contact.isNotBlank()) {
                val labelKind = if (isVideo) "Video call" else "Call"
                val viaText = when {
                    explicitApp != null -> " on $explicitApp"
                    simHint != null -> " via $simHint"
                    else -> ""
                }
                return PlanStep(
                    stepId = 1,
                    description = "$labelKind '$contact'$viaText",
                    action = UIAction.PlaceCall(contact, simHint, explicitApp, isVideo),
                    riskLevel = RiskLevel.HIGH,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
        }

        // Send WhatsApp message (e.g. "send whatsapp to mom saying I am home")
        WHATSAPP_REGEX.find(cleanTask)?.let { m ->
            val contact = m.groupValues[1].trim()
            val msg = m.groupValues[2].trim()
            if (contact.isNotBlank() && msg.isNotBlank()) {
                return PlanStep(
                    stepId = 1,
                    description = "Send WhatsApp message to '$contact'",
                    action = UIAction.SendWhatsAppMessage(contact, msg),
                    riskLevel = RiskLevel.HIGH,
                    requiresUserApproval = true
                )
            }
        }

        // Send SMS (e.g. "send sms to dad saying hello" / "text mom I reached")
        SMS_REGEX.find(cleanTask)?.let { m ->
            val contact = m.groupValues[1].trim()
            val msg = m.groupValues[2].trim()
            if (contact.isNotBlank() && msg.isNotBlank()) {
                return PlanStep(
                    stepId = 1,
                    description = "Send SMS to '$contact'",
                    action = UIAction.SendSms(contact, msg),
                    riskLevel = RiskLevel.HIGH,
                    requiresUserApproval = true
                )
            }
        }

        // Maps navigation
        if (lower.startsWith("navigate to ") || lower.startsWith("directions to ") || lower.startsWith("route to ")) {
            val dest = extractAfterKeywords(cleanTask, listOf("navigate to ", "directions to ", "route to ")).trim()
            if (dest.isNotBlank()) {
                return PlanStep(1, "Navigate to '$dest'", UIAction.OpenMapsNavigation(dest))
            }
        }

        // Local weather & forecast queries (uses Coarse Location via LocalWeatherHelper when available)
        if (LocalWeatherHelper.isLocalWeatherQuery(lower)) {
            return PlanStep(
                stepId = 1,
                description = "Check local weather for '$cleanTask'",
                action = UIAction.InAppWebSearch(cleanTask),
                riskLevel = RiskLevel.LOW
            )
        }

        // Dual Search Rule:
        // (A) Explicit app mentioned: "search <query> on/in Google|Chrome|ChatGPT|YouTube"
        SEARCH_IN_APP_REGEX.find(cleanTask)?.let { m ->
            val query = cleanSearchQuery(m.groupValues[1].trim())
            val appName = m.groupValues[2].trim()
            if (query.isNotBlank() && appName.isNotBlank()) {
                return PlanStep(
                    stepId = 1,
                    description = "Search '$query' in $appName",
                    action = UIAction.SearchInApp(appName, query),
                    riskLevel = RiskLevel.LOW,
                    settleDelayMs = 1200L
                )
            }
        }
        // (B) Prefix app search: "google <query>" or "search on chatgpt <query>"
        SEARCH_PREFIX_APP_REGEX.find(cleanTask)?.let { m ->
            val appName = m.groupValues[1].trim()
            val query = cleanSearchQuery(m.groupValues[2].trim())
            if (query.isNotBlank() && appName.isNotBlank()) {
                return PlanStep(
                    stepId = 1,
                    description = "Search '$query' in $appName",
                    action = UIAction.SearchInApp(appName, query),
                    riskLevel = RiskLevel.LOW,
                    settleDelayMs = 1200L
                )
            }
        }
        if (lower.startsWith("google ")) {
            val q = cleanSearchQuery(cleanTask.substring(7).trim())
            if (q.isNotBlank()) {
                return PlanStep(1, "Search '$q' in Google", UIAction.SearchInApp("google", q))
            }
        }
        // (C) Plain "search <query>" (NO app mentioned) -> In-App Web Search using default search engine setting!
        if (lower.startsWith("search for ") || lower.startsWith("search ") || lower.startsWith("look up ")) {
            val q = cleanSearchQuery(extractAfterKeywords(cleanTask, listOf("search for ", "search ", "look up ")).trim())
            if (q.isNotBlank()) {
                return PlanStep(
                    stepId = 1,
                    description = "In-app web search for '$q'",
                    action = UIAction.InAppWebSearch(q),
                    riskLevel = RiskLevel.LOW
                )
            }
        }
        if (cleanTask.endsWith("সার্চ করো") || cleanTask.endsWith("খোঁজো")) {
            val q = cleanTask.removeSuffix("সার্চ করো").removeSuffix("খোঁজো").trim()
            if (q.isNotBlank()) {
                return PlanStep(1, "In-app web search for '$q'", UIAction.InAppWebSearch(q))
            }
        }

        // Standalone "play <song>" -> Direct PlayMedia intent (respects user's default music app)
        if (lower.startsWith("play ")) {
            val q = cleanMediaQuery(cleanTask.substring(5).trim())
            if (q.isNotBlank()) {
                return PlanStep(
                    stepId = 1,
                    description = "Play '$q'",
                    action = UIAction.PlayMedia(query = q),
                    settleDelayMs = 1500L
                )
            }
        }

        return null
    }

    private fun buildCompoundPlan(
        segments: List<String>,
        screenObservation: ScreenObservation?,
        appResolver: AppResolver?
    ): List<PlanStep>? {
        val steps = mutableListOf<PlanStep>()
        var currentAppPackage: String? = null
        var nextId = 1

        for ((index, rawSeg) in segments.withIndex()) {
            val seg = rawSeg.trim()
            if (seg.isEmpty()) continue
            val lower = seg.lowercase(Locale.ROOT)

            // Recipe 1: YouTube + search OR play (FIXES "open YouTube and search a Hindi song"!)
            if (currentAppPackage == YOUTUBE_PACKAGE && isPlayOrSearchCommand(lower, seg)) {
                val query = extractMediaOrSearchQuery(seg)
                val shouldAutoPlay = isPlayOnlyCommand(lower, seg)
                steps.add(
                    PlanStep(
                        stepId = nextId++,
                        description = "Tap YouTube Search button",
                        action = UIAction.Tap(
                            UiTarget(
                                contentDescription = "Search",
                                viewIdResourceName = "menu_search",
                                alternativeLabels = listOf("Search YouTube", "Search", "সার্চ")
                            )
                        ),
                        riskLevel = RiskLevel.LOW,
                        precondition = Precondition.ScreenStable(),
                        postcondition = Postcondition.ActionResultCompleted,
                        targetHint = StepTargetHint.YOUTUBE_SEARCH_BUTTON,
                        settleDelayMs = 600L
                    )
                )
                steps.add(
                    PlanStep(
                        stepId = nextId++,
                        description = "Search for '$query' on YouTube",
                        action = UIAction.InputText(
                            text = query,
                            target = UiTarget(
                                viewIdResourceName = "search_edit_text",
                                contentDescription = "Search YouTube",
                                alternativeLabels = listOf("Search YouTube", "Search", "search_edit_text")
                            ),
                            submit = true
                        ),
                        riskLevel = RiskLevel.LOW,
                        precondition = Precondition.ScreenStable(),
                        postcondition = Postcondition.ScreenChanged(),
                        targetHint = StepTargetHint.SEARCH_INPUT_FIELD,
                        settleDelayMs = 1500L
                    )
                )
                if (shouldAutoPlay) {
                    steps.add(
                        PlanStep(
                            stepId = nextId++,
                            description = "Tap first matching video result for '$query'",
                            action = UIAction.Tap(
                                UiTarget(
                                    contentDescription = query,
                                    alternativeLabels = listOf("video", "Play", query)
                                )
                            ),
                            riskLevel = RiskLevel.LOW,
                            precondition = Precondition.ScreenStable(),
                            postcondition = Postcondition.ScreenChanged(),
                            targetHint = StepTargetHint.FIRST_VIDEO_RESULT,
                            settleDelayMs = 1000L
                        )
                    )
                }
                continue
            }

            // Recipe 2: Open Blinkit/Amazon/Flipkart/Google/Chrome/ChatGPT/<any app> AND search <query>
            if (currentAppPackage != null && isSearchOnlyCommand(lower, seg)) {
                val query = extractMediaOrSearchQuery(seg)
                val hasNativeSearchIntent = currentAppPackage in setOf(
                    "com.android.chrome",
                    "com.google.android.googlequicksearchbox",
                    YOUTUBE_PACKAGE
                )
                if (hasNativeSearchIntent) {
                    steps.add(
                        PlanStep(
                            stepId = nextId++,
                            description = "Search '$query' in active app",
                            action = UIAction.SearchInApp(currentAppPackage, query),
                            riskLevel = RiskLevel.LOW,
                            settleDelayMs = 1200L
                        )
                    )
                } else {
                    // Generic apps (Blinkit, Amazon, Flipkart, Swiggy, Zomato, ChatGPT, etc.)
                    // Use live Accessibility search bar tap + submit!
                    steps.add(
                        PlanStep(
                            stepId = nextId++,
                            description = "Tap Search bar in active app",
                            action = UIAction.Tap(
                                UiTarget(
                                    contentDescription = "Search",
                                    viewIdResourceName = "search",
                                    alternativeLabels = listOf(
                                        "Search", "Search for", "Search products", "What are you looking for",
                                        "Find", "Ask anything", "Message", "সার্চ"
                                    )
                                )
                            ),
                            riskLevel = RiskLevel.LOW,
                            precondition = Precondition.ScreenStable(),
                            postcondition = Postcondition.ActionResultCompleted,
                            isOptional = true,
                            targetHint = StepTargetHint.GENERIC_SEARCH_BUTTON,
                            settleDelayMs = 700L
                        )
                    )
                    steps.add(
                        PlanStep(
                            stepId = nextId++,
                            description = "Type '$query' in search field and submit",
                            action = UIAction.InputText(
                                text = query,
                                target = UiTarget(
                                    viewIdResourceName = "search",
                                    contentDescription = "Search",
                                    alternativeLabels = listOf("Search", "Search for", "Ask anything", "Message")
                                ),
                                submit = true
                            ),
                            riskLevel = RiskLevel.LOW,
                            precondition = Precondition.ScreenStable(),
                            postcondition = Postcondition.ScreenChanged(),
                            targetHint = StepTargetHint.SEARCH_INPUT_FIELD,
                            settleDelayMs = 1200L
                        )
                    )
                }
                continue
            }

            // Recipe 3: Camera click photo
            if (currentAppPackage != null && isCameraPackage(currentAppPackage) && isTakePhotoCommand(lower, seg)) {
                steps.add(
                    PlanStep(
                        stepId = nextId++,
                        description = "Ensure Photo mode is selected",
                        action = UIAction.Tap(
                            UiTarget(text = "Photo", contentDescription = "Photo", alternativeLabels = listOf("Photo", "Camera", "ফটো", "ছবি"))
                        ),
                        isOptional = true,
                        targetHint = StepTargetHint.CAMERA_PHOTO_MODE,
                        settleDelayMs = 400L
                    )
                )
                steps.add(
                    PlanStep(
                        stepId = nextId++,
                        description = "Tap Camera Shutter to capture photo",
                        action = UIAction.Tap(
                            UiTarget(
                                contentDescription = "Shutter",
                                viewIdResourceName = "shutter_button",
                                alternativeLabels = listOf("Shutter", "Take photo", "Take picture", "Capture", "Take a photo", "শটার", "ছবি")
                            )
                        ),
                        targetHint = StepTargetHint.CAMERA_SHUTTER_BUTTON,
                        settleDelayMs = 800L
                    )
                )
                continue
            }

            // Recipe 4: Camera record video
            if (currentAppPackage != null && isCameraPackage(currentAppPackage) && isRecordVideoCommand(lower, seg)) {
                steps.add(
                    PlanStep(
                        stepId = nextId++,
                        description = "Switch Camera to Video mode",
                        action = UIAction.Tap(
                            UiTarget(text = "Video", contentDescription = "Video", alternativeLabels = listOf("Video", "Switch to video", "Record video", "ভিডিও"))
                        ),
                        isOptional = true,
                        targetHint = StepTargetHint.CAMERA_VIDEO_MODE,
                        settleDelayMs = 700L
                    )
                )
                steps.add(
                    PlanStep(
                        stepId = nextId++,
                        description = "Tap Record button to start recording video",
                        action = UIAction.Tap(
                            UiTarget(
                                contentDescription = "Record",
                                viewIdResourceName = "shutter_button",
                                alternativeLabels = listOf("Record", "Start recording", "Start video", "Record video", "Shutter", "রেকর্ড")
                            )
                        ),
                        targetHint = StepTargetHint.CAMERA_RECORD_BUTTON,
                        settleDelayMs = 800L
                    )
                )
                continue
            }

            val universal = buildUniversalAssistantStep(seg, appResolver)
            val step = universal?.copy(stepId = nextId++) ?: buildSingleStep(
                segment = seg,
                stepId = nextId++,
                screenObservation = if (index == 0) screenObservation else null,
                appResolver = appResolver,
                isFollowingAppLaunch = currentAppPackage != null
            ) ?: return null

            if (step.action is UIAction.LaunchTarget) {
                currentAppPackage = step.action.packageName
            }
            steps.add(step)
        }

        return steps.ifEmpty { null }
    }

    private fun buildStandaloneCameraPlan(cleanTask: String, appResolver: AppResolver?): List<PlanStep>? {
        val lower = cleanTask.lowercase(Locale.ROOT)
        val isPhoto = isTakePhotoCommand(lower, cleanTask)
        val isVideo = isRecordVideoCommand(lower, cleanTask)
        if (!isPhoto && !isVideo) return null

        val cameraPkg = resolvePackage("camera", appResolver) ?: "com.android.camera"
        val steps = mutableListOf(
            PlanStep(1, "Launch Camera application '$cameraPkg'", UIAction.LaunchTarget(cameraPkg), RiskLevel.LOW, Precondition.AppInstalled(cameraPkg), Postcondition.AppForeground(cameraPkg), settleDelayMs = 1200L)
        )
        if (isVideo) {
            steps.add(PlanStep(2, "Switch Camera to Video mode", UIAction.Tap(UiTarget(text = "Video", contentDescription = "Video", alternativeLabels = listOf("Video", "Switch to video", "Record video", "ভিডিও"))), isOptional = true, targetHint = StepTargetHint.CAMERA_VIDEO_MODE, settleDelayMs = 700L))
            steps.add(PlanStep(3, "Tap Record button to start recording video", UIAction.Tap(UiTarget(contentDescription = "Record", viewIdResourceName = "shutter_button", alternativeLabels = listOf("Record", "Start recording", "Start video", "Shutter", "রেকর্ড"))), targetHint = StepTargetHint.CAMERA_RECORD_BUTTON, settleDelayMs = 800L))
        } else {
            steps.add(PlanStep(2, "Ensure Photo mode is selected", UIAction.Tap(UiTarget(text = "Photo", contentDescription = "Photo", alternativeLabels = listOf("Photo", "Camera", "ফটো", "ছবি"))), isOptional = true, targetHint = StepTargetHint.CAMERA_PHOTO_MODE, settleDelayMs = 400L))
            steps.add(PlanStep(3, "Tap Camera Shutter to capture photo", UIAction.Tap(UiTarget(contentDescription = "Shutter", viewIdResourceName = "shutter_button", alternativeLabels = listOf("Shutter", "Take photo", "Take picture", "Capture", "শটার", "ছবি"))), targetHint = StepTargetHint.CAMERA_SHUTTER_BUTTON, settleDelayMs = 800L))
        }
        return steps
    }

    private fun buildSingleStep(
        segment: String,
        stepId: Int,
        screenObservation: ScreenObservation?,
        appResolver: AppResolver?,
        isFollowingAppLaunch: Boolean
    ): PlanStep? {
        val cleanTask = stripPolitePrefix(segment.trim())
        val lowerTask = cleanTask.lowercase(Locale.ROOT)
        if (cleanTask.isEmpty()) return null

        return when {
            lowerTask.startsWith("type ") || lowerTask.startsWith("input ") || lowerTask.startsWith("enter ") -> {
                val payload = extractAfterKeywords(cleanTask, listOf("type ", "input ", "enter ")).trim()
                if (payload.isEmpty()) return null
                val inMatch = TYPE_INTO_REGEX.find(payload)
                val textToInput = inMatch?.groupValues?.get(1)?.trim() ?: payload
                val fieldHint = inMatch?.groupValues?.get(2)?.trim()?.takeIf { it.isNotEmpty() }
                val editableTarget = resolveEditableTarget(fieldHint, screenObservation)
                val isSensitiveField = fieldHint?.let { isSensitiveInputHint(it) } == true ||
                    editableTarget.allCandidateLabels().any { isSensitiveInputHint(it) }
                PlanStep(
                    stepId = stepId,
                    description = if (isSensitiveField) "Input [REDACTED] text" else "Input text '$textToInput'",
                    action = UIAction.InputText(textToInput, editableTarget),
                    riskLevel = if (isSensitiveField) RiskLevel.HIGH else RiskLevel.MEDIUM,
                    precondition = Precondition.ScreenStable(),
                    postcondition = Postcondition.ActionResultCompleted,
                    requiresUserApproval = isSensitiveField
                )
            }

            lowerTask.startsWith("open ") || lowerTask.startsWith("launch ") || lowerTask.startsWith("start ") ||
                cleanTask.endsWith("খোলো") || cleanTask.endsWith("খুলুন") || cleanTask.endsWith("খুলে") ||
                cleanTask.endsWith("চালু করো") || cleanTask.endsWith("চালু করুন") -> {
                val appTarget = extractLaunchTarget(cleanTask)
                val ambiguousTargets = setOf("", "it", "this", "that", "app", "something")
                if (appTarget.lowercase(Locale.ROOT) in ambiguousTargets) return null
                val resolvedPackage = resolvePackage(appTarget, appResolver) ?: return null
                val risk = if (isHighRiskApp(resolvedPackage)) RiskLevel.HIGH else RiskLevel.LOW
                PlanStep(
                    stepId = stepId,
                    description = "Launch target application '$resolvedPackage'",
                    action = UIAction.LaunchTarget(resolvedPackage),
                    riskLevel = risk,
                    precondition = Precondition.AppInstalled(resolvedPackage),
                    postcondition = Postcondition.AppForeground(resolvedPackage),
                    settleDelayMs = 1200L
                )
            }

            lowerTask.startsWith("long press ") || lowerTask.startsWith("long click ") -> {
                val targetName = extractAfterKeywords(cleanTask, listOf("long press ", "long click ")).trim()
                if (targetName.isEmpty()) return null
                val target = resolveTapTarget(targetName, screenObservation)
                val isDangerous = isDangerousAction(targetName)
                PlanStep(stepId, "Long press UI element '$targetName'", UIAction.LongPress(target), if (isDangerous) RiskLevel.CRITICAL else RiskLevel.LOW, if (isFollowingAppLaunch) Precondition.ScreenStable() else Precondition.ScreenElementPresent(target), Postcondition.ActionResultCompleted, isDangerous)
            }

            lowerTask.startsWith("swipe ") -> {
                val w = screenObservation?.screenWidth?.takeIf { it > 0 } ?: 1080
                val h = screenObservation?.screenHeight?.takeIf { it > 0 } ?: 2400
                val (sx, sy, ex, ey) = when {
                    lowerTask.contains("left") -> listOf(w * 0.8f, h * 0.5f, w * 0.2f, h * 0.5f)
                    lowerTask.contains("right") -> listOf(w * 0.2f, h * 0.5f, w * 0.8f, h * 0.5f)
                    lowerTask.contains("down") -> listOf(w * 0.5f, h * 0.25f, w * 0.5f, h * 0.75f)
                    else -> listOf(w * 0.5f, h * 0.75f, w * 0.5f, h * 0.25f)
                }
                PlanStep(stepId, "Swipe ${lowerTask.removePrefix("swipe ").trim()}", UIAction.Swipe(sx, sy, ex, ey), RiskLevel.LOW, Precondition.ScreenStable(), Postcondition.ScreenChanged())
            }

            lowerTask == "back" || lowerTask == "press back" || lowerTask == "go back" ||
                cleanTask.contains("পিছনে যাও") || cleanTask.contains("ব্যাক করো") ->
                PlanStep(stepId, "Press system back button", UIAction.PressBack, RiskLevel.LOW, Precondition.ScreenStable(), Postcondition.ScreenChanged())

            lowerTask.contains("scroll") || cleanTask.contains("স্ক্রল") -> {
                val forward = !lowerTask.contains("up") && !cleanTask.contains("উপরে")
                PlanStep(stepId, if (forward) "Scroll down" else "Scroll up", UIAction.Scroll(forward), RiskLevel.LOW, Precondition.ScreenStable(), Postcondition.ScreenChanged())
            }

            lowerTask.startsWith("tap ") || lowerTask.startsWith("click ") ||
                cleanTask.endsWith("ট্যাপ করো") || cleanTask.endsWith("ট্যাপ করুন") ||
                cleanTask.endsWith("ক্লিক করো") || cleanTask.endsWith("ক্লিক করুন") -> {
                val targetName = extractTapTarget(cleanTask)
                if (targetName.isEmpty()) return null
                val target = resolveTapTarget(targetName, screenObservation)
                val isDangerous = isDangerousAction(targetName)
                PlanStep(stepId, "Tap UI element '$targetName'", UIAction.Tap(target), if (isDangerous) RiskLevel.CRITICAL else RiskLevel.LOW, if (isFollowingAppLaunch) Precondition.ScreenStable() else Precondition.ScreenElementPresent(target), Postcondition.ActionResultCompleted, isDangerous)
            }

            else -> null
        }
    }

    private fun parseContactAndSim(raw: String): Pair<String, String?> {
        val cleaned = raw.trim()
        val simRegex = Regex("""(?i)\b(?:via|using|from|with|on)?\s*(jio|airtel|vi|vodafone|bsnl|sim\s*1|sim\s*2)\s*$""")
        val match = simRegex.find(cleaned)
        return if (match != null) {
            val contact = cleaned.removeRange(match.range).trim()
            val sim = match.groupValues[1].trim()
            contact to sim
        } else {
            cleaned to null
        }
    }

    private fun parseTimeFromText(lower: String): Pair<Int, Int>? {
        val match = Regex("""(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""").find(lower) ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        val amPm = match.groupValues[3]
        if (amPm == "pm" && hour in 1..11) hour += 12
        if (amPm == "am" && hour == 12) hour = 0
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    private fun parseDurationSeconds(lower: String): Int? {
        val match = Regex("""(\d+)\s*(hour|hours|hr|hrs|minute|minutes|min|mins|second|seconds|sec|secs|মিনিট|ঘণ্টা|সেকেন্ড)""").find(lower) ?: return null
        val num = match.groupValues[1].toIntOrNull() ?: return null
        return when (match.groupValues[2]) {
            "hour", "hours", "hr", "hrs", "ঘণ্টা" -> num * 3600
            "minute", "minutes", "min", "mins", "মিনিট" -> num * 60
            else -> num
        }
    }

    private fun resolvePackage(appTarget: String, appResolver: AppResolver?): String? {
        return if (appResolver != null) {
            appResolver.resolvePackageName(appTarget)
        } else if (VALID_PACKAGE_REGEX.matches(appTarget)) {
            appTarget
        } else {
            when (appTarget.lowercase(Locale.ROOT)) {
                "settings", "সেটিংস" -> "com.android.settings"
                "youtube", "ইউটিউব" -> YOUTUBE_PACKAGE
                "camera", "ক্যামেরা" -> "com.android.camera"
                "whatsapp", "হোয়াটসঅ্যাপ", "হোয়াটসঅ্যাপ" -> "com.whatsapp"
                "chrome", "ক্রোম" -> "com.android.chrome"
                "chatgpt", "চ্যাটজিপিটি" -> "com.openai.chatgpt"
                else -> null
            }
        }
    }

    private fun resolveTapTarget(targetName: String, screenObservation: ScreenObservation?): UiTarget {
        val matchingElem = screenObservation?.elements?.firstOrNull { elem ->
            elem.isVisible && elem.isEnabled && (
                elem.text?.contains(targetName, ignoreCase = true) == true ||
                    elem.contentDescription?.contains(targetName, ignoreCase = true) == true ||
                    elem.viewIdResourceName?.contains(targetName, ignoreCase = true) == true
                )
        }
        return if (matchingElem != null) {
            UiTarget(matchingElem.text ?: targetName, matchingElem.viewIdResourceName, matchingElem.contentDescription, bounds = matchingElem.bounds)
        } else {
            UiTarget(text = targetName, contentDescription = targetName)
        }
    }

    private fun resolveEditableTarget(fieldHint: String?, screenObservation: ScreenObservation?): UiTarget {
        val elements = screenObservation?.elements.orEmpty()
        val matched = if (!fieldHint.isNullOrBlank()) {
            elements.firstOrNull { elem ->
                elem.isVisible && elem.isEnabled && elem.isEditable && (
                    elem.text?.contains(fieldHint, ignoreCase = true) == true ||
                        elem.contentDescription?.contains(fieldHint, ignoreCase = true) == true ||
                        elem.viewIdResourceName?.contains(fieldHint, ignoreCase = true) == true
                    )
            }
        } else {
            elements.firstOrNull { it.isVisible && it.isEnabled && it.isEditable && it.isFocused }
                ?: elements.firstOrNull { it.isVisible && it.isEnabled && it.isEditable }
        }
        return when {
            matched != null -> UiTarget(viewIdResourceName = matched.viewIdResourceName, contentDescription = matched.contentDescription, bounds = matched.bounds)
            !fieldHint.isNullOrBlank() -> UiTarget(text = fieldHint, contentDescription = fieldHint)
            else -> UiTarget()
        }
    }

    internal fun splitCompoundSegments(cleanTask: String): List<String> {
        val lower = cleanTask.lowercase(Locale.ROOT)
        if ((lower.startsWith("type ") || lower.startsWith("input ") || lower.startsWith("enter ")) &&
            !lower.contains(" and then ") && !lower.contains(" then ")
        ) {
            return listOf(cleanTask)
        }

        val normalized = cleanTask.replace(Regex("""(.+?)\s*খুলে\s+(.+)""")) { m ->
            "${m.groupValues[1].trim()} খোলো এবং ${m.groupValues[2].trim()}"
        }

        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < normalized.length) {
            val ch = normalized[i]
            if (ch == '"' || ch == '\'') {
                inQuotes = !inQuotes
                current.append(ch)
                i++
                continue
            }
            if (!inQuotes) {
                val matchedConj = CONJUNCTIONS.firstOrNull { conj ->
                    normalized.regionMatches(i, conj, 0, conj.length, ignoreCase = true)
                }
                if (matchedConj != null) {
                    val seg = current.toString().trim()
                    if (seg.isNotEmpty()) result.add(seg)
                    current.clear()
                    i += matchedConj.length
                    continue
                }
            }
            current.append(ch)
            i++
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) result.add(tail)
        return result.ifEmpty { listOf(cleanTask) }
    }

    private fun isPlayOnlyCommand(lower: String, raw: String): Boolean =
        lower.startsWith("play ") || raw.contains("চালাও") || raw.contains("চালিয়ে দাও") ||
            raw.contains("চালিয়ে দাও") || raw.contains("প্লে করো")

    private fun isSearchOnlyCommand(lower: String, raw: String): Boolean =
        lower.startsWith("search for ") || lower.startsWith("search ") || lower.startsWith("find ") ||
            raw.contains("সার্চ করো") || raw.contains("সার্চ") || raw.contains("খোঁজো")

    private fun isPlayOrSearchCommand(lower: String, raw: String): Boolean =
        isPlayOnlyCommand(lower, raw) || isSearchOnlyCommand(lower, raw)

    private fun extractMediaOrSearchQuery(segment: String): String {
        val raw = segment.trim()
        val lower = raw.lowercase(Locale.ROOT)
        val cleaned = when {
            lower.startsWith("search for ") -> raw.substring(11).trim()
            lower.startsWith("search ") -> raw.substring(7).trim()
            lower.startsWith("find ") -> raw.substring(5).trim()
            lower.startsWith("play ") -> raw.substring(5).trim()
            else -> raw
                .removeSuffix("চালিয়ে দাও")
                .removeSuffix("চালিয়ে দাও")
                .removeSuffix("চালাও")
                .removeSuffix("প্লে করো")
                .removeSuffix("সার্চ করো")
                .removeSuffix("খোঁজো")
                .trim()
        }
        return cleanMediaQuery(cleaned)
    }

    private fun cleanMediaQuery(rawQuery: String): String {
        val q = rawQuery.trim()
        val genericOnly = setOf("", "a song", "song", "music", "some music", "any song", "একটা গান", "গান", "একটি গান")
        if (q.lowercase(Locale.ROOT) in genericOnly) return "trending songs"
        // Strip leading filler articles ("a Hindi song" -> "Hindi song")
        return q.replace(Regex("(?i)^(a|an|the)\\s+"), "").trim()
    }

    private fun cleanSearchQuery(rawQuery: String): String =
        rawQuery.trim().trim('"', '\'').replace(Regex("(?i)\\s+(on|in)\\s+$"), "").trim()

    private fun isTakePhotoCommand(lower: String, raw: String): Boolean =
        lower.contains("click a photo") || lower.contains("click photo") ||
            lower.contains("take a photo") || lower.contains("take photo") ||
            lower.contains("take a picture") || lower.contains("take picture") ||
            lower.contains("capture photo") || lower.contains("capture a photo") ||
            raw.contains("ছবি তোলো") || raw.contains("ফটো তোলো") || raw.contains("ছবি ক্লিক") || raw.contains("ফটো ক্লিক")

    private fun isRecordVideoCommand(lower: String, raw: String): Boolean =
        lower.contains("record video") || lower.contains("record a video") ||
            lower.contains("shoot video") || lower.contains("take a video") ||
            raw.contains("ভিডিও রেকর্ড") || raw.contains("ভিডিও করো") || raw.contains("ভিডিও তোলো")

    private fun isCameraPackage(pkg: String): Boolean = pkg.lowercase(Locale.ROOT).contains("camera")

    private fun stripPolitePrefix(input: String): String {
        var cleaned = input.trim()
        val prefixes = listOf(
            "can you please ", "could you please ", "would you please ", "will you please ",
            "okay you do a thing ", "ok you do a thing ", "do one thing ", "do a thing ",
            "can you ", "could you ", "would you ", "please ", "kindly ",
            "hey jarvix ", "hi jarvix ", "hey jarvis ", "hi jarvis ",
            "ok jarvix ", "ok jarvis ", "okay jarvix ", "okay jarvis ",
            "jarvix ", "jarvis ", "okay ", "ok ", "actually ", "just ", "bro ",
            "আচ্ছা একটা কাজ করো ", "একটা কাজ করো "
        )
        var changed = true
        while (changed) {
            changed = false
            val lower = cleaned.lowercase(Locale.ROOT)
            for (p in prefixes) {
                if (lower.startsWith(p)) {
                    cleaned = cleaned.substring(p.length).trim()
                    changed = true
                    break
                }
            }
        }
        while (cleaned.endsWith("?") || cleaned.endsWith("!") || cleaned.endsWith(".")) {
            cleaned = cleaned.dropLast(1).trim()
        }
        return cleaned
    }

    private fun extractLaunchTarget(cleanTask: String): String {
        val lower = cleanTask.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("open ") -> cleanTask.substring(5).trim()
            lower.startsWith("launch ") -> cleanTask.substring(7).trim()
            lower.startsWith("start ") -> cleanTask.substring(6).trim()
            cleanTask.endsWith("খোলো") -> cleanTask.removeSuffix("খোলো").trim()
            cleanTask.endsWith("খুলুন") -> cleanTask.removeSuffix("খুলুন").trim()
            cleanTask.endsWith("খুলে") -> cleanTask.removeSuffix("খুলে").trim()
            cleanTask.endsWith("চালু করো") -> cleanTask.removeSuffix("চালু করো").trim()
            cleanTask.endsWith("চালু করুন") -> cleanTask.removeSuffix("চালু করুন").trim()
            else -> cleanTask
        }
    }

    private fun extractTapTarget(cleanTask: String): String {
        val lower = cleanTask.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("tap ") -> cleanTask.substring(4).trim()
            lower.startsWith("click ") -> cleanTask.substring(6).trim()
            else -> cleanTask.removeSuffix("ট্যাপ করো").removeSuffix("ট্যাপ করুন")
                .removeSuffix("ক্লিক করো").removeSuffix("ক্লিক করুন").trim()
        }
    }

    private fun extractAfterKeywords(input: String, keywords: List<String>): String {
        val lower = input.lowercase(Locale.ROOT)
        for (kw in keywords) {
            val idx = lower.indexOf(kw)
            if (idx >= 0) return input.substring(idx + kw.length).trim()
        }
        return ""
    }

    private fun isHighRiskApp(packageName: String): Boolean {
        val lower = packageName.lowercase(Locale.ROOT)
        return lower.contains("settings") || lower.contains("bank") || lower.contains("wallet") || lower.contains("pay")
    }

    private fun isSensitiveInputHint(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return lower.contains("password") || lower.contains("pin") || lower.contains("otp") ||
            lower.contains("cvv") || lower.contains("card") || lower.contains("পাসওয়ার্ড") || lower.contains("পিন")
    }

    private fun isDangerousAction(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        val dangerousKeywords = listOf(
            "delete", "format", "uninstall", "clear all", "factory reset",
            "pay now", "confirm payment", "transfer", "purchase", "buy now",
            "erase", "wipe", "remove account", "sign out", "logout", "submit payment",
            "ডিলিট", "মুছে ফেলো", "আনইনস্টল", "ফরম্যাট", "রিসেট", "পেমেন্ট", "ট্রান্সফার", "অর্ডার"
        )
        return dangerousKeywords.any { lower.contains(it) }
    }

    private fun invalidPlan(taskPrompt: String, reason: String) =
        ExecutionPlan(taskPrompt, emptyList(), RiskLevel.LOW, false, reason)

    companion object {
        const val YOUTUBE_PACKAGE = "com.google.android.youtube"
        private val VALID_PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
        private val TYPE_INTO_REGEX = Regex("""(?i)^(.+?)\s+(?:in|into)\s+(.+)$""")
        private val WHATSAPP_REGEX = Regex("""(?i)^(?:send\s+)?whatsapp(?:\s+message)?\s+(?:to\s+)?(.+?)\s+(?:saying|message|text|that|:)\s+(.+)$""")
        private val SMS_REGEX = Regex("""(?i)^(?:send\s+sms|send\s+text|send\s+message|text|message)\s+(?:to\s+)?(.+?)\s+(?:saying|message|that|:)\s+(.+)$""")
        private val SEARCH_IN_APP_REGEX = Regex("""(?i)^(?:search\s+for|search|look\s+up|find)\s+(.+?)\s+(?:on|in)\s+(google|chrome|chatgpt|chat\s*gpt|youtube|maps|browser|গুগল|ক্রোম|চ্যাটজিপিটি|ইউটিউব)$""")
        private val SEARCH_PREFIX_APP_REGEX = Regex("""(?i)^(?:search\s+)?(?:on|in)\s+(google|chrome|chatgpt|chat\s*gpt|youtube|maps|browser)\s+(?:for\s+)?(.+)$""")
        private val CALL_APP_REGEX = Regex("""(?i)\b(?:on|via|using|in|through)\s+(whatsapp\s+business|whatsapp|telegram|meet|google\s+meet|হোয়াটসঅ্যাপ|হোয়াটসঅ্যাপ|টেলিগ্রাম)\s*$""")
        private val CONJUNCTIONS = listOf(" এবং তারপর ", " and then ", " তারপর ", " then ", " এবং ", " and ", " আর ", ", ")
    }
}
