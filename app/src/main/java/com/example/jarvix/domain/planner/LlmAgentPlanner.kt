package com.example.jarvix.domain.planner

import com.example.jarvix.domain.autonomy.RiskLevel
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiTarget
import com.example.jarvix.domain.provider.LlmOptions
import com.example.jarvix.domain.provider.LlmProvider

/**
 * Result of LLM-assisted universal tool routing for natural-language requests that don't match
 * deterministic patterns (handles arbitrary English, Bengali, and Banglish phrasing).
 */
sealed interface LlmRouteDecision {
    data class ExecutePlan(val plan: ExecutionPlan) : LlmRouteDecision
    data object AnswerAsConversation : LlmRouteDecision
}

object LlmAgentPlanner {

    private val TOOL_SYSTEM_PROMPT = """
        You are JarviX, an Android AI assistant with real device tools.
        For the user message, decide whether to invoke ONE device tool OR answer as normal conversation.
        Respond with ONLY a single compact JSON object (no markdown fences, no extra prose):
        - Normal chat/Q&A (no phone action needed): {"tool":"chat"}
        - Take screenshot: {"tool":"take_screenshot"}
        - System action: {"tool":"system_global","action":"home|recents|notifications|quick_settings|lock"}
        - Flashlight: {"tool":"flashlight","enabled":true|false}
        - Volume: {"tool":"volume","direction":"up|down|mute|unmute|max","stream":"media|ring|alarm"}
        - Set alarm: {"tool":"set_alarm","hour":0-23,"minute":0-59,"label":"optional"}
        - Set timer: {"tool":"set_timer","seconds":60,"label":"optional"}
        - Open settings panel: {"tool":"settings_panel","panel":"wifi|internet|bluetooth|sound|display"}
        - Place phone/VoIP/video call: {"tool":"place_call","contact":"name or number","sim":"optional e.g. jio/airtel/1/2","app":"optional whatsapp|whatsapp_business|telegram|meet","video":false}
        - Send SMS: {"tool":"send_sms","contact":"name or number","message":"text"}
        - Send WhatsApp: {"tool":"send_whatsapp","contact":"name or number","message":"text"}
        - Maps navigation: {"tool":"navigate","destination":"place"}
        - Open app: {"tool":"open_app","app":"app name"}
        - Search in specific app (YouTube/Google/Chrome/ChatGPT): {"tool":"search_in_app","app":"youtube|google|chrome|chatgpt|name","query":"text"}
        - In-app web search + discuss (NO app mentioned): {"tool":"web_search","query":"text"}
        - Read current screen text aloud/summarize: {"tool":"read_screen"}
    """.trimIndent()

    suspend fun routeWithLlm(
        userTask: String,
        llmProvider: LlmProvider,
        modelName: String? = null
    ): LlmRouteDecision {
        val raw = try {
            llmProvider.generateResponse(
                prompt = userTask,
                options = LlmOptions(
                    temperature = 0.0f,
                    maxTokens = 160,
                    systemInstruction = TOOL_SYSTEM_PROMPT,
                    modelName = modelName
                )
            )
        } catch (_: Exception) {
            return LlmRouteDecision.AnswerAsConversation
        }

        val step = parseToolJsonToPlanStep(raw) ?: return LlmRouteDecision.AnswerAsConversation
        return LlmRouteDecision.ExecutePlan(
            ExecutionPlan(
                taskPrompt = userTask,
                steps = listOf(step),
                overallRisk = step.riskLevel,
                isExecutable = true
            )
        )
    }

    internal fun parseToolJsonToPlanStep(rawResponse: String): PlanStep? {
        val start = rawResponse.indexOf('{')
        val end = rawResponse.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val fields = parseFlatJsonObject(rawResponse.substring(start, end + 1)) ?: return null

        fun optString(key: String, default: String = ""): String = fields[key] ?: default
        fun optBoolean(key: String, default: Boolean): Boolean =
            fields[key]?.lowercase()?.toBooleanStrictOrNull() ?: default
        fun optInt(key: String, default: Int): Int =
            fields[key]?.toIntOrNull() ?: fields[key]?.toDoubleOrNull()?.toInt() ?: default

        return when (optString("tool").lowercase().trim()) {
            "chat", "" -> null
            "take_screenshot" -> PlanStep(
                stepId = 1,
                description = "Take a screenshot",
                action = UIAction.TakeScreenshot,
                riskLevel = RiskLevel.LOW,
                postcondition = Postcondition.ActionResultCompleted
            )
            "system_global" -> {
                val act = optString("action").trim()
                if (act.isBlank()) return null
                PlanStep(
                    stepId = 1,
                    description = "Perform system action '$act'",
                    action = UIAction.SystemGlobal(act),
                    riskLevel = if (act.equals("lock", ignoreCase = true)) RiskLevel.MEDIUM else RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "flashlight" -> {
                val on = optBoolean("enabled", true)
                PlanStep(
                    stepId = 1,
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
                    stepId = 1,
                    description = "Adjust $stream volume ($dir)",
                    action = UIAction.AdjustVolume(dir, stream),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "set_alarm" -> PlanStep(
                stepId = 1,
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
                stepId = 1,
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
                    stepId = 1,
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
                val app = optString("app").takeIf { it.isNotBlank() }
                val video = optBoolean("video", false)
                PlanStep(
                    stepId = 1,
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
                    stepId = 1,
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
                    stepId = 1,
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
                    stepId = 1,
                    description = "Navigate to '$dest'",
                    action = UIAction.OpenMapsNavigation(dest),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "open_app" -> {
                val app = optString("app").trim()
                if (app.isBlank()) return null
                PlanStep(
                    stepId = 1,
                    description = "Launch app '$app'",
                    action = UIAction.LaunchTarget(app),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted,
                    settleDelayMs = 1000L
                )
            }
            "search_in_app" -> {
                val app = optString("app").trim()
                val query = optString("query").trim()
                if (app.isBlank() || query.isBlank()) return null
                PlanStep(
                    stepId = 1,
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
                    stepId = 1,
                    description = "In-app web search for '$query'",
                    action = UIAction.InAppWebSearch(query),
                    riskLevel = RiskLevel.LOW,
                    postcondition = Postcondition.ActionResultCompleted
                )
            }
            "read_screen" -> PlanStep(
                stepId = 1,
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
