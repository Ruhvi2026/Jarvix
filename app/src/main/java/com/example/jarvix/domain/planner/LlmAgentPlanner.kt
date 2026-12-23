package com.example.jarvix.domain.planner

import com.example.jarvix.domain.autonomy.RiskLevel
import com.example.jarvix.domain.intent.VoiceCommandNormalizer
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.provider.LlmOptions
import com.example.jarvix.domain.provider.LlmProvider

/**
 * Result of AI-first universal tool routing for natural-language requests in any phrasing
 * (English, Bengali, Banglish, conversational fillers like "okay you do a thing...").
 */
sealed interface LlmRouteDecision {
    data class ExecutePlan(val plan: ExecutionPlan) : LlmRouteDecision
    data object AnswerAsConversation : LlmRouteDecision
    data object FallbackToLocalPlanner : LlmRouteDecision
}

object LlmAgentPlanner {

    private val TOOL_SYSTEM_PROMPT = """
        You are JarviX, an Android AI assistant with real device tools.
        Read the user's message carefully (ignore conversational fillers like "okay do a thing", "bro just", "আচ্ছা").
        Decide whether to execute 1 or more device tools OR answer as normal conversation.
        Respond with ONLY a single compact JSON object (no markdown fences, no extra prose).
        For a multi-step task, use: {"steps":[{...},{...}]}
        For a single task, use either {"tool":...} or {"steps":[{"tool":...}]}.
        Available tools:
        - Normal chat/Q&A (no phone action needed): {"tool":"chat"}
        - Take screenshot: {"tool":"take_screenshot"}
        - System action: {"tool":"system_global","action":"home|recents|notifications|quick_settings|lock"}
        - Flashlight: {"tool":"flashlight","enabled":true|false}
        - Volume: {"tool":"volume","direction":"up|down|mute|unmute|max","stream":"media|ring|alarm"}
        - Set alarm: {"tool":"set_alarm","hour":0-23,"minute":0-59,"label":"optional"}
        - Set timer: {"tool":"set_timer","seconds":60,"label":"optional"}
        - Open settings panel: {"tool":"settings_panel","panel":"wifi|internet|bluetooth|sound|display"}
        - Place phone/VoIP/video call: {"tool":"place_call","contact":"name or number","sim":"optional jio/airtel/1/2","app":"optional whatsapp|whatsapp_business|telegram|meet","video":false}
        - Send SMS: {"tool":"send_sms","contact":"name or number","message":"text"}
        - Send WhatsApp message: {"tool":"send_whatsapp","contact":"name or number","message":"text"}
        - Maps navigation: {"tool":"navigate","destination":"place"}
        - Open app: {"tool":"open_app","app":"app name"}
        - Search inside an app (YouTube/Google/Chrome/ChatGPT/Blinkit/etc.): {"tool":"search_in_app","app":"app name","query":"text"}
        - In-app web search + discuss (NO app mentioned): {"tool":"web_search","query":"text"}
        - Read current screen text aloud/summarize: {"tool":"read_screen"}
    """.trimIndent()

    suspend fun routeWithLlm(
        userTask: String,
        llmProvider: LlmProvider,
        modelName: String? = null,
        activeContextNote: String? = null
    ): LlmRouteDecision {
        val sysPrompt = if (!activeContextNote.isNullOrBlank()) {
            "$TOOL_SYSTEM_PROMPT\n\nActive screen/task context:\n$activeContextNote"
        } else {
            TOOL_SYSTEM_PROMPT
        }
        val raw = try {
            llmProvider.generateResponse(
                prompt = userTask,
                options = LlmOptions(
                    temperature = 0.0f,
                    maxTokens = 260,
                    systemInstruction = sysPrompt,
                    modelName = modelName
                )
            )
        } catch (_: Exception) {
            return LlmRouteDecision.FallbackToLocalPlanner
        }

        val steps = parseToolJsonToPlanSteps(raw)
            ?: return LlmRouteDecision.AnswerAsConversation
        if (steps.isEmpty()) return LlmRouteDecision.AnswerAsConversation

        return LlmRouteDecision.ExecutePlan(
            ExecutionPlan(
                taskPrompt = userTask,
                steps = steps,
                overallRisk = steps.maxOf { it.riskLevel },
                isExecutable = true
            )
        )
    }

    /**
     * Parses either a single-step JSON (`{"tool":"..."}`) or a multi-step JSON
     * (`{"steps":[{"tool":"..."}, {"tool":"..."}]}`) into validated [PlanStep]s.
     * Returns null when the response is `{"tool":"chat"}` or unparseable.
     */
    internal fun parseToolJsonToPlanSteps(rawResponse: String): List<PlanStep>? {
        val start = rawResponse.indexOf('{')
        val end = rawResponse.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val root = rawResponse.substring(start, end + 1)

        // Check for multi-step "steps": [ ... ]
        val stepsKeyMatch = Regex(""""steps"\s*:\s*\[""").find(root)
        if (stepsKeyMatch != null) {
            val arrayStart = stepsKeyMatch.range.last + 1
            val stepObjects = extractJsonObjectsFromArray(root, arrayStart)
            if (stepObjects.isNotEmpty()) {
                val parsed = stepObjects.mapIndexedNotNull { idx, objStr ->
                    parseSingleToolObject(objStr, stepId = idx + 1)
                }
                return parsed.ifEmpty { null }
            }
        }

        val single = parseSingleToolObject(root, stepId = 1) ?: return null
        return listOf(single)
    }

    /** Backwards-compatible single-step helper used by existing unit tests. */
    internal fun parseToolJsonToPlanStep(rawResponse: String): PlanStep? =
        parseToolJsonToPlanSteps(rawResponse)?.firstOrNull()

    private fun extractJsonObjectsFromArray(src: String, startIndex: Int): List<String> {
        val objects = mutableListOf<String>()
        var i = startIndex
        var depth = 0
        var objStart = -1
        var inString = false
        var escaped = false

        while (i < src.length) {
            val ch = src[i]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> {
                        if (depth == 0) objStart = i
                        depth++
                    }
                    '}' -> {
                        depth--
                        if (depth == 0 && objStart >= 0) {
                            objects.add(src.substring(objStart, i + 1))
                            objStart = -1
                        }
                    }
                    ']' -> if (depth == 0) break
                }
            }
            i++
        }
        return objects
    }

    private fun parseSingleToolObject(objJson: String, stepId: Int): PlanStep? {
        val fields = parseFlatJsonObject(objJson) ?: return null

        fun optString(key: String, default: String = ""): String = fields[key] ?: default
        fun optBoolean(key: String, default: Boolean): Boolean =
            fields[key]?.lowercase()?.toBooleanStrictOrNull() ?: default
        fun optInt(key: String, default: Int): Int =
            fields[key]?.toIntOrNull() ?: fields[key]?.toDoubleOrNull()?.toInt() ?: default

        return when (optString("tool").lowercase().trim()) {
            "chat", "" -> null
            "take_screenshot" -> PlanStep(
                stepId = stepId,
                description = "Take a screenshot",
                action = UIAction.TakeScreenshot,
                riskLevel = RiskLevel.LOW,
                postcondition = Postcondition.ActionResultCompleted
            )
            "system_global" -> {
                val act = optString("action").trim()
                if (act.isBlank()) return null
                PlanStep(
                    stepId = stepId,
                    description = "Perform system action '$act'",
                    action = UIAction.SystemGlobal(act),
                    riskLevel = if (act.equals("lock", ignoreCase = true)) RiskLevel.MEDIUM else RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "flashlight" -> {
                val on = optBoolean("enabled", true)
                PlanStep(
                    stepId = stepId,
                    description = if (on) "Turn flashlight ON" else "Turn flashlight OFF",
                    action = UIAction.ToggleFlashlight(on),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "volume" -> {
                val dir = optString("direction", "up").trim()
                val stream = optString("stream", "media").trim()
                PlanStep(
                    stepId = stepId,
                    description = "Adjust $stream volume ($dir)",
                    action = UIAction.AdjustVolume(dir, stream),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "set_alarm" -> PlanStep(
                stepId = stepId,
                description = "Set alarm for ${optInt("hour", 7)}:${"%02d".format(optInt("minute", 0))}",
                action = UIAction.SetAlarm(
                    hour = optInt("hour", 7),
                    minute = optInt("minute", 0),
                    label = optString("label").takeIf { it.isNotBlank() }
                ),
                riskLevel = RiskLevel.LOW,
                postcondition = Postcondition.ActionResultCompleted
            )
            "set_timer" -> PlanStep(
                stepId = stepId,
                description = "Set timer for ${optInt("seconds", 60)} seconds",
                action = UIAction.SetTimer(
                    seconds = optInt("seconds", 60),
                    label = optString("label").takeIf { it.isNotBlank() }
                ),
                riskLevel = RiskLevel.LOW,
                postcondition = Postcondition.ActionResultCompleted
            )
            "settings_panel" -> {
                val panel = optString("panel", "wifi").trim()
                PlanStep(
                    stepId = stepId,
                    description = "Open $panel settings panel",
                    action = UIAction.OpenSettingsPanel(panel),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "place_call" -> {
                val contact = optString("contact").trim()
                if (contact.isBlank()) return null
                val sim = optString("sim").takeIf { it.isNotBlank() }
                val app = optString("app").takeIf { it.isNotBlank() }?.let { VoiceCommandNormalizer.normalizeLower(it) }
                val video = optBoolean("video", false)
                PlanStep(
                    stepId = stepId,
                    description = "${if (video) "Video call" else "Call"} '$contact'${when { app != null -> " on $app"; sim != null -> " via $sim"; else -> "" }}",
                    action = UIAction.PlaceCall(contact, sim, app, video),
                    riskLevel = RiskLevel.HIGH,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "send_sms" -> {
                val contact = optString("contact").trim()
                val msg = optString("message").trim()
                if (contact.isBlank() || msg.isBlank()) return null
                PlanStep(
                    stepId = stepId,
                    description = "Send SMS to '$contact': $msg",
                    action = UIAction.SendSms(contact, msg),
                    riskLevel = RiskLevel.HIGH,
                    requiresUserApproval = true,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "send_whatsapp" -> {
                val contact = optString("contact").trim()
                val msg = optString("message").trim()
                if (contact.isBlank() || msg.isBlank()) return null
                PlanStep(
                    stepId = stepId,
                    description = "Send WhatsApp to '$contact': $msg",
                    action = UIAction.SendWhatsAppMessage(contact, msg),
                    riskLevel = RiskLevel.HIGH,
                    requiresUserApproval = true,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "navigate" -> {
                val dest = optString("destination").trim()
                if (dest.isBlank()) return null
                PlanStep(
                    stepId = stepId,
                    description = "Navigate to '$dest'",
                    action = UIAction.OpenMapsNavigation(dest),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "open_app" -> {
                val app = VoiceCommandNormalizer.normalizeForCommand(optString("app").trim())
                if (app.isBlank()) return null
                PlanStep(
                    stepId = stepId,
                    description = "Launch app '$app'",
                    action = UIAction.LaunchTarget(app),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted,
                    settleDelayMs = 1000L
                )
            }
            "search_in_app" -> {
                val app = VoiceCommandNormalizer.normalizeForCommand(optString("app").trim())
                val query = optString("query").trim()
                if (app.isBlank() || query.isBlank()) return null
                PlanStep(
                    stepId = stepId,
                    description = "Search '$query' in $app",
                    action = UIAction.SearchInApp(app, query),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted,
                    settleDelayMs = 1200L
                )
            }
            "web_search" -> {
                val query = optString("query").trim()
                if (query.isBlank()) return null
                PlanStep(
                    stepId = stepId,
                    description = "In-app web search for '$query'",
                    action = UIAction.InAppWebSearch(query),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "read_screen" -> PlanStep(
                stepId = stepId,
                description = "Read active screen text",
                action = UIAction.ReadActiveScreen,
                riskLevel = RiskLevel.LOW,
                postcondition = Postcondition.ActionResultCompleted
            )
            else -> null
        }
    }

    /**
     * Minimal, pure-Kotlin flat JSON object parser (works identically on Android and JVM unit tests
     * without relying on Android stubbed org.json.JSONObject).
     */
    private fun parseFlatJsonObject(json: String): Map<String, String>? {
        val result = linkedMapOf<String, String>()
        var i = 0
        val n = json.length
        fun skipWs() { while (i < n && json[i].isWhitespace()) i++ }
        fun readString(): String? {
            if (i >= n || json[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < n) {
                val ch = json[i++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= n) return null
                        when (val esc = json[i++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > n) return null
                                val code = json.substring(i, i + 4).toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> return null
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            return null
        }

        skipWs()
        if (i >= n || json[i] != '{') return null
        i++
        skipWs()
        if (i < n && json[i] == '}') return result

        while (i < n) {
            skipWs()
            val key = readString() ?: return null
            skipWs()
            if (i >= n || json[i] != ':') return null
            i++
            skipWs()
            if (i >= n) return null
            val value: String = if (json[i] == '"') {
                readString() ?: return null
            } else {
                val start = i
                while (i < n && json[i] != ',' && json[i] != '}' && !json[i].isWhitespace()) i++
                val token = json.substring(start, i)
                if (token.isEmpty()) return null
                if (token == "null") "" else token
            }
            result[key] = value
            skipWs()
            if (i >= n) return null
            when (json[i]) {
                ',' -> i++
                '}' -> {
                    i++
                    skipWs()
                    return if (i == n) result else null
                }
                else -> return null
            }
        }
        return null
    }
}
