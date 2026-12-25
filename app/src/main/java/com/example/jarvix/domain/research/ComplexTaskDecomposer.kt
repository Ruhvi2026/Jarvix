package com.example.jarvix.domain.research

import com.example.jarvix.device.app.AppResolver
import com.example.jarvix.domain.provider.LlmOptions
import com.example.jarvix.domain.provider.LlmProvider
import kotlinx.coroutines.CancellationException

/**
 * Decomposes complex multi-app / multi-item comparison requests (English, Bengali, Banglish)
 * into a structured [ComparisonTaskPlan] matrix of (platform, query) cells.
 */
object ComplexTaskDecomposer {

    private const val MAX_CELLS = 12

    private val DECOMPOSE_SYSTEM_PROMPT = """
        You are JarviX Task Decomposer.
        Break the user's complex comparison/research request into platforms and search queries.
        First check if CRITICAL details are missing:
        - For GROCERY_COMPARE: location/pincode (unless user already gave one OR confirmed the saved address).
        - For FLIGHT_COMPARE: travel date and preferred time window (and origin/destination if missing).
        If critical details are missing AND skip_clarification is false, return:
        {
          "needs_clarification": true,
          "domain": "GROCERY_COMPARE|FLIGHT_COMPARE|GENERAL_COMPARE",
          "missing": ["pincode", "date", "time"],
          "question": "ONE short polite question in user's language (bn/banglish/en) asking for the missing details. If a saved address is provided, ask to confirm searching for that saved address or give a new one."
        }
        Otherwise respond with ONLY ONE compact JSON object (no markdown fences, no extra prose):
        {
          "needs_clarification": false,
          "domain": "GROCERY_COMPARE|FLIGHT_COMPARE|GENERAL_COMPARE",
          "platforms": ["Blinkit", "BigBasket", "Zepto"],
          "queries": ["Amul Butter 500g", "Amul Taaza Milk 1L", "Brown Bread"],
          "criteria": "short comparison criteria (e.g. lowest price & pack size, or cheapest price with good timing)",
          "lang": "bn|en|banglish"
        }
        Rules:
        - Correct voice-typing mistakes (e.g. "blink kids" -> "Blinkit", "sector"/"zepto" -> "Zepto", "big basket" -> "BigBasket").
        - Keep max 3 platforms and max 4 queries.
        - If user asks to compare flights without naming apps, return platforms: ["Google Flights", "MakeMyTrip", "Ixigo"].
        - If user asks to compare groceries without naming apps, return platforms: ["Blinkit", "BigBasket", "Zepto"].
    """.trimIndent()

    suspend fun decomposeOrClarify(
        goal: String,
        llmProvider: LlmProvider,
        modelName: String? = null,
        appResolver: AppResolver? = null,
        savedProfile: SavedLocationProfile = SavedLocationProfile(),
        skipClarification: Boolean = false
    ): DecomposeResult {
        val userPrompt = buildString {
            appendLine("Goal: $goal")
            appendLine("skip_clarification: $skipClarification")
            if (savedProfile.hasLocation()) {
                appendLine("Saved phone address/location: ${savedProfile.displayLocation()}")
            } else {
                appendLine("Saved phone address/location: NONE")
            }
            appendLine("Saved flight preference: ${savedProfile.flightPreference}")
        }
        val raw = try {
            llmProvider.generateResponse(
                prompt = userPrompt,
                options = LlmOptions(
                    temperature = 0.0f,
                    maxTokens = 280,
                    systemInstruction = DECOMPOSE_SYSTEM_PROMPT,
                    modelName = modelName,
                    timeoutMillis = 20_000
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }

        if (!skipClarification) {
            parseClarificationJson(raw, goal, savedProfile.hasLocation())?.let { return it }
        }

        val plan = parsePlanJson(raw, goal, appResolver) ?: buildFallbackPlan(goal, appResolver)
        return DecomposeResult.Ready(plan)
    }

    suspend fun decompose(
        goal: String,
        llmProvider: LlmProvider,
        modelName: String? = null,
        appResolver: AppResolver? = null
    ): ComparisonTaskPlan {
        return when (val res = decomposeOrClarify(goal, llmProvider, modelName, appResolver, skipClarification = true)) {
            is DecomposeResult.Ready -> res.plan
            is DecomposeResult.NeedsClarification -> buildFallbackPlan(goal, appResolver)
        }
    }

    internal fun parseClarificationJson(
        rawResponse: String,
        originalGoal: String,
        hasSavedLocation: Boolean
    ): DecomposeResult.NeedsClarification? {
        val start = rawResponse.indexOf('{')
        val end = rawResponse.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = rawResponse.substring(start, end + 1)

        val needsMatch = Regex(""""needs_clarification"\s*:\s*(true|false)""", RegexOption.IGNORE_CASE)
            .find(json)?.groupValues?.get(1)?.lowercase()
        if (needsMatch != "true") return null

        val domain = TaskDomain.fromString(extractStringField(json, "domain"))
        val missing = extractStringArray(json, "missing").filter { it.isNotBlank() }
        val question = extractStringField(json, "question")?.takeIf { it.isNotBlank() } ?: return null
        return DecomposeResult.NeedsClarification(
            originalGoal = originalGoal,
            domain = domain,
            missingFields = missing,
            question = question,
            usedSavedProfile = hasSavedLocation
        )
    }

    /**
     * Extracts a 6-digit Indian pincode if present in user's clarification reply.
     */
    fun extractIndianPincode(text: String): String? {
        return Regex("""\b[1-9]\d{5}\b""").find(text)?.value
    }

    internal fun parsePlanJson(
        rawResponse: String,
        fallbackGoal: String,
        appResolver: AppResolver? = null
    ): ComparisonTaskPlan? {
        val start = rawResponse.indexOf('{')
        val end = rawResponse.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = rawResponse.substring(start, end + 1)

        val domain = TaskDomain.fromString(extractStringField(json, "domain"))
        val platforms = extractStringArray(json, "platforms")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .ifEmpty { PlatformCatalog.defaultPlatformsForDomain(domain) }
            .take(3)

        val queries = extractStringArray(json, "queries")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf(fallbackGoal.trim()) }
            .take(4)

        val criteria = extractStringField(json, "criteria")
            ?.takeIf { it.isNotBlank() }
            ?: if (domain == TaskDomain.FLIGHT_COMPARE) "lowest price and convenient timing" else "lowest price and pack size"

        val lang = extractStringField(json, "lang")?.takeIf { it.isNotBlank() } ?: "en"

        val strategy = when {
            domain == TaskDomain.GROCERY_COMPARE && queries.size > 1 -> ComparisonStrategy.PRE_PAYMENT_CHECKOUT
            domain == TaskDomain.FLIGHT_COMPARE -> ComparisonStrategy.PRE_PAYMENT_CHECKOUT
            else -> ComparisonStrategy.QUICK_LISTING
        }

        val cells = buildList {
            var idx = 0
            if (strategy == ComparisonStrategy.PRE_PAYMENT_CHECKOUT) {
                // One consolidated platform session: add all items / select flight -> go to Pre-Payment Summary
                val joinedQuery = queries.joinToString(", ")
                val firstSearchQuery = queries.first()
                for (platform in platforms) {
                    if (idx >= MAX_CELLS) break
                    val pkg = PlatformCatalog.resolvePackage(platform, appResolver)
                    add(
                        ComparisonCell(
                            cellIndex = idx++,
                            platformName = platform,
                            resolvedPackage = pkg,
                            fallbackSearchUrl = PlatformCatalog.buildFallbackUrl(platform, firstSearchQuery),
                            query = joinedQuery
                        )
                    )
                }
            } else {
                for (platform in platforms) {
                    val pkg = PlatformCatalog.resolvePackage(platform, appResolver)
                    for (q in queries) {
                        if (idx >= MAX_CELLS) break
                        add(
                            ComparisonCell(
                                cellIndex = idx++,
                                platformName = platform,
                                resolvedPackage = pkg,
                                fallbackSearchUrl = PlatformCatalog.buildFallbackUrl(platform, q),
                                query = q
                            )
                        )
                    }
                }
            }
        }
        if (cells.isEmpty()) return null

        return ComparisonTaskPlan(
            goal = fallbackGoal,
            domain = domain,
            cells = cells,
            evaluationCriteria = criteria,
            userLanguageHint = lang,
            strategy = strategy,
            targetItems = queries
        )
    }

    internal fun buildFallbackPlan(goal: String, appResolver: AppResolver?): ComparisonTaskPlan {
        val lower = goal.lowercase()
        val domain = when {
            lower.contains("flight") || lower.contains("ফ্লাইট") || lower.contains("ticket") -> TaskDomain.FLIGHT_COMPARE
            lower.contains("blinkit") || lower.contains("zepto") || lower.contains("bigbasket") ||
                lower.contains("milk") || lower.contains("grocery") -> TaskDomain.GROCERY_COMPARE
            else -> TaskDomain.GENERAL_COMPARE
        }
        val platforms = PlatformCatalog.defaultPlatformsForDomain(domain)
        val cells = platforms.mapIndexed { idx, platform ->
            ComparisonCell(
                cellIndex = idx,
                platformName = platform,
                resolvedPackage = PlatformCatalog.resolvePackage(platform, appResolver),
                fallbackSearchUrl = PlatformCatalog.buildFallbackUrl(platform, goal),
                query = goal
            )
        }
        return ComparisonTaskPlan(
            goal = goal,
            domain = domain,
            cells = cells,
            evaluationCriteria = if (domain == TaskDomain.FLIGHT_COMPARE) "lowest price and good timing" else "lowest price",
            userLanguageHint = if (goal.any { it in '\u0980'..'\u09FF' }) "bn" else "en"
        )
    }

    private fun extractStringField(json: String, key: String): String? {
        val pattern = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""")
        val match = pattern.find(json) ?: return null
        return unescapeJson(match.groupValues[1])
    }

    private fun extractStringArray(json: String, key: String): List<String> {
        val arrPattern = Regex(""""${Regex.escape(key)}"\s*:\s*\[(.*?)]""", setOf(RegexOption.DOT_MATCHES_ALL))
        val inner = arrPattern.find(json)?.groupValues?.get(1) ?: return emptyList()
        val itemPattern = Regex(""""((?:\\.|[^"\\])*)"""")
        return itemPattern.findAll(inner).map { unescapeJson(it.groupValues[1]) }.toList()
    }

    private fun unescapeJson(value: String): String {
        return value
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")
            .replace("\\t", "\t")
    }
}
