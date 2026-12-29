package com.example.jarvix.domain.research

import com.example.jarvix.domain.provider.LlmOptions
import com.example.jarvix.domain.provider.LlmProvider
import kotlinx.coroutines.CancellationException

/**
 * Turns structured [ComparisonScratchpad] evidence into a concise ranked comparison report
 * (Markdown summary + 2-3 sentence spoken digest), with a local deterministic fallback so
 * collected prices/timings are never lost if the final synthesis LLM call fails.
 */
object ComparisonSynthesizer {

    private val SYNTHESIS_SYSTEM_PROMPT = """
        You are Jarvis Comparison Analyst.
        Given structured extracted data from multiple apps/websites, produce a clear, honest comparison.
        Rules:
        - NEVER invent prices, timings, or items that are not present in the JSON data.
        - If a platform/item was SKIPPED or UNAVAILABLE, state that clearly.
        - Highlight pack-size differences (e.g., 500g vs 1kg) or flight stops/timings clearly.
        - For groceries, show cheapest per-item AND best single-platform vs split-cart total when prices exist.
        - For pre-payment checkout comparison, clearly show Subtotal + Fees/Taxes/Delivery = Final Payable Total.
        - Any auto-applied coupons are kept as-is; NO manual coupons or card/bank offers were applied. State this clearly.
        - For flights, pick (1) Cheapest option and (2) Best balance of price + timing.
        - Match the user's language hint ("bn" = Bengali, "banglish" = Banglish/Bengali, "en" = English).
        Output format:
        BEST_PICK: <one line recommendation>
        SPOKEN: <concise 1-2 sentence spoken summary>
        REPORT:
        <markdown comparison table and notes>
    """.trimIndent()

    suspend fun synthesize(
        plan: ComparisonTaskPlan,
        scratchpad: ComparisonScratchpad,
        llmProvider: LlmProvider,
        modelName: String? = null,
        previousBestPrices: Map<String, Double> = emptyMap()
    ): ComparisonReport {
        val compactData = scratchpad.toCompactJson()
        val cellResults = scratchpad.getCellResults()
        val deltas = computePriceDeltas(cellResults, previousBestPrices)
        val matrixRows = buildMatrixRows(cellResults, deltas)
        val (winningPlatform, winningItems) = computeWinnerPlatform(plan, cellResults)

        val raw = try {
            llmProvider.generateResponse(
                prompt = buildString {
                    appendLine("Language hint: ${plan.userLanguageHint}")
                    if (deltas.isNotEmpty()) {
                        appendLine("Price deltas vs last check (negative = cheaper now): $deltas")
                    }
                    appendLine("Data:")
                    append(compactData)
                },
                options = LlmOptions(
                    temperature = 0.2f,
                    maxTokens = 700,
                    systemInstruction = SYNTHESIS_SYSTEM_PROMPT,
                    modelName = modelName,
                    timeoutMillis = 25_000
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }

        val base = if (raw.isNotBlank()) {
            parseSynthesisResponse(plan, cellResults, raw)
        } else {
            buildDeterministicFallbackReport(plan, cellResults)
        }
        return base.copy(
            winningPlatform = winningPlatform,
            winningItems = winningItems,
            priceDeltasByKey = deltas,
            itemComparisonRows = matrixRows,
            basePriceDisclaimer = ComparisonReport.DEFAULT_BASE_PRICE_DISCLAIMER
        )
    }

    internal fun priceKey(query: String, platform: String): String =
        "${query.lowercase().trim()}::${platform.lowercase().trim()}"

    internal fun computePriceDeltas(
        cellResults: List<ComparisonCellResult>,
        previousBestPrices: Map<String, Double>
    ): Map<String, Double> {
        if (previousBestPrices.isEmpty()) return emptyMap()
        val deltas = linkedMapOf<String, Double>()
        cellResults.forEach { cr ->
            val currentMin = cr.findings
                .filter { it.available && it.priceInr != null }
                .minOfOrNull { it.priceInr!! } ?: return@forEach
            val key = priceKey(cr.cell.query, cr.cell.platformName)
            val prev = previousBestPrices[key] ?: return@forEach
            val diff = currentMin - prev
            if (kotlin.math.abs(diff) >= 0.5) {
                deltas[key] = diff
            }
        }
        return deltas
    }

    internal fun buildMatrixRows(
        cellResults: List<ComparisonCellResult>,
        deltas: Map<String, Double>
    ): List<ComparisonMatrixRow> {
        val minByQuery = mutableMapOf<String, Double>()
        cellResults.forEach { cr ->
            val qKey = cr.cell.query.lowercase().trim()
            val best = cr.findings.filter { it.available && it.priceInr != null }.minOfOrNull { it.priceInr!! }
            if (best != null) {
                val cur = minByQuery[qKey]
                if (cur == null || best < cur) minByQuery[qKey] = best
            }
        }

        val rows = mutableListOf<ComparisonMatrixRow>()
        cellResults.forEach { cr ->
            val qKey = cr.cell.query.lowercase().trim()
            val delta = deltas[priceKey(cr.cell.query, cr.cell.platformName)]
            if (cr.findings.isEmpty()) {
                rows.add(
                    ComparisonMatrixRow(
                        query = cr.cell.query,
                        platform = cr.cell.platformName,
                        title = cr.note ?: "No data",
                        variantOrTiming = null,
                        priceInr = null,
                        priceDeltaInr = null,
                        isLowestForQuery = false,
                        status = cr.status
                    )
                )
            } else {
                cr.findings.forEach { f ->
                    val minForQ = minByQuery[qKey]
                    val isLowest = f.available && f.priceInr != null && minForQ != null && f.priceInr == minForQ
                    rows.add(
                        ComparisonMatrixRow(
                            query = cr.cell.query,
                            platform = f.platform,
                            title = f.title,
                            variantOrTiming = f.variantOrTiming,
                            priceInr = f.priceInr,
                            itemsSubtotalInr = f.itemsSubtotalInr,
                            feesBreakdown = f.feesBreakdown,
                            priceDeltaInr = delta,
                            isLowestForQuery = isLowest,
                            status = if (f.available) CellExecutionStatus.COMPLETED else CellExecutionStatus.UNAVAILABLE
                        )
                    )
                }
            }
        }
        return rows
    }

    internal fun computeWinnerPlatform(
        plan: ComparisonTaskPlan,
        cellResults: List<ComparisonCellResult>
    ): Pair<String?, List<String>> {
        val allQueries = plan.cells.map { it.query }.distinct()
        val totalsByPlatform = mutableMapOf<String, Pair<Int, Double>>()
        cellResults.groupBy { it.cell.platformName }.forEach { (platform, list) ->
            val pricedItems = list.mapNotNull { cr ->
                cr.findings.filter { it.available && it.priceInr != null }.minOfOrNull { it.priceInr!! }
            }
            if (pricedItems.isNotEmpty()) {
                totalsByPlatform[platform] = pricedItems.size to pricedItems.sum()
            }
        }
        val winner = totalsByPlatform.entries
            .sortedWith(compareByDescending<Map.Entry<String, Pair<Int, Double>>> { it.value.first }.thenBy { it.value.second })
            .firstOrNull()?.key
        return winner to if (winner != null) allQueries else emptyList()
    }

    internal fun parseSynthesisResponse(
        plan: ComparisonTaskPlan,
        cellResults: List<ComparisonCellResult>,
        raw: String
    ): ComparisonReport {
        val bestPick = Regex("""BEST_PICK:\s*(.+)""").find(raw)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotBlank() } ?: "See comparison below"
        val spoken = Regex("""SPOKEN:\s*(.+)""").find(raw)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotBlank() } ?: bestPick
        val reportBody = if (raw.contains("REPORT:")) {
            raw.substringAfter("REPORT:").trim()
        } else {
            raw.trim()
        }

        // If the LLM generates a valid markdown table but skips the surrounding text,
        // or just generates the markdown without the explicit markers, fall back to our deterministic markdown.
        val finalMarkdown = if (reportBody.contains("|") && (reportBody.contains("-") || reportBody.contains("–") || reportBody.lines().count { it.contains("|") } >= 2)) {
            reportBody.ifBlank { bestPick }
        } else {
            buildDeterministicFallbackReport(plan, cellResults).markdownSummary
        }

        return ComparisonReport(
            goal = plan.goal,
            domain = plan.domain,
            markdownSummary = finalMarkdown,
            spokenSummary = spoken,
            bestOverallRecommendation = bestPick,
            cellResults = cellResults,
            basePriceDisclaimer = ComparisonReport.DEFAULT_BASE_PRICE_DISCLAIMER
        )
    }

    internal fun buildDeterministicFallbackReport(
        plan: ComparisonTaskPlan,
        cellResults: List<ComparisonCellResult>
    ): ComparisonReport {
        val priced = cellResults.flatMap { it.findings }.filter { it.priceInr != null && it.available }
        val cheapest = priced.minByOrNull { it.priceInr ?: Double.MAX_VALUE }
        val bestPick = if (cheapest != null) {
            "${cheapest.platform}: ${cheapest.title} (₹${cheapest.priceInr})"
        } else {
            "No priced options could be extracted."
        }

        val md = buildString {
            appendLine("### Comparison Results")
            appendLine()
            appendLine("> ${ComparisonReport.DEFAULT_BASE_PRICE_DISCLAIMER}")
            appendLine()
            appendLine("| Platform | Item / Query | Variant / Timing | Subtotal | Fees / Taxes | Final Payable | Status |")
            appendLine("| :--- | :--- | :--- | :--- | :--- | :--- | :--- |")
            cellResults.forEach { cr ->
                if (cr.findings.isEmpty()) {
                    appendLine("| ${cr.cell.platformName} | ${cr.cell.query} | - | - | - | - | ${cr.status.name} |")
                } else {
                    cr.findings.forEach { f ->
                        val subtotalStr = f.itemsSubtotalInr?.let { "₹$it" } ?: "-"
                        val feesStr = f.feesBreakdown ?: "-"
                        val priceStr = f.priceInr?.let { "₹$it" } ?: "-"
                        val variant = f.variantOrTiming ?: "-"
                        val st = if (f.available) "Found" else "Unavailable"
                        appendLine("| ${f.platform} | ${f.title} | $variant | $subtotalStr | $feesStr | $priceStr | $st |")
                    }
                }
            }
        }

        val (winner, winItems) = computeWinnerPlatform(plan, cellResults)
        val rows = buildMatrixRows(cellResults, emptyMap())
        return ComparisonReport(
            goal = plan.goal,
            domain = plan.domain,
            markdownSummary = md.trim(),
            spokenSummary = bestPick,
            bestOverallRecommendation = bestPick,
            cellResults = cellResults,
            winningPlatform = winner,
            winningItems = winItems,
            itemComparisonRows = rows,
            basePriceDisclaimer = ComparisonReport.DEFAULT_BASE_PRICE_DISCLAIMER
        )
    }
}
