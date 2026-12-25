package com.example.jarvix.domain.research

enum class TaskDomain {
    GROCERY_COMPARE,
    FLIGHT_COMPARE,
    GENERAL_COMPARE;

    companion object {
        fun fromString(value: String?): TaskDomain = when (value?.lowercase()?.trim()) {
            "grocery", "grocery_compare", "quick_commerce" -> GROCERY_COMPARE
            "flight", "flight_compare", "flights", "travel" -> FLIGHT_COMPARE
            else -> GENERAL_COMPARE
        }
    }
}

enum class ComparisonStrategy {
    QUICK_LISTING,
    PRE_PAYMENT_CHECKOUT
}

enum class CellExecutionStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    SKIPPED,
    UNAVAILABLE,
    FAILED
}

data class ComparisonCell(
    val cellIndex: Int,
    val platformName: String,
    val resolvedPackage: String?,
    val fallbackSearchUrl: String?,
    val query: String
)

data class ComparisonTaskPlan(
    val goal: String,
    val domain: TaskDomain,
    val cells: List<ComparisonCell>,
    val evaluationCriteria: String,
    val userLanguageHint: String = "en",
    val strategy: ComparisonStrategy = ComparisonStrategy.PRE_PAYMENT_CHECKOUT,
    val targetItems: List<String> = emptyList()
)

data class ExtractedFinding(
    val cellIndex: Int,
    val platform: String,
    val query: String,
    val title: String,
    val variantOrTiming: String? = null,
    val priceInr: Double? = null,
    val itemsSubtotalInr: Double? = null,
    val feesBreakdown: String? = null,
    val extraNote: String? = null,
    val available: Boolean = true
)

data class ComparisonCellResult(
    val cell: ComparisonCell,
    val status: CellExecutionStatus,
    val findings: List<ExtractedFinding> = emptyList(),
    val note: String? = null
)

data class ComparisonMatrixRow(
    val query: String,
    val platform: String,
    val title: String,
    val variantOrTiming: String?,
    val priceInr: Double?,
    val itemsSubtotalInr: Double? = null,
    val feesBreakdown: String? = null,
    val priceDeltaInr: Double? = null,
    val isLowestForQuery: Boolean = false,
    val status: CellExecutionStatus = CellExecutionStatus.COMPLETED
)

data class ComparisonReport(
    val goal: String,
    val domain: TaskDomain,
    val markdownSummary: String,
    val spokenSummary: String,
    val bestOverallRecommendation: String,
    val cellResults: List<ComparisonCellResult>,
    val winningPlatform: String? = null,
    val winningItems: List<String> = emptyList(),
    val priceDeltasByKey: Map<String, Double> = emptyMap(),
    val itemComparisonRows: List<ComparisonMatrixRow> = emptyList(),
    val basePriceDisclaimer: String = DEFAULT_BASE_PRICE_DISCLAIMER
) {
    companion object {
        const val DEFAULT_BASE_PRICE_DISCLAIMER =
            "Final pre-payment price (any auto-applied coupons kept; no manual coupons or card/bank offers applied)."
    }
}

data class SavedAddressEntry(
    val id: String,
    val label: String,
    val city: String = "",
    val pincode: String = "",
    val addressLine: String = "",
    val isDefault: Boolean = false
) {
    fun displayText(): String = listOf(addressLine, city, pincode)
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(", ")

    fun toProfile(flightPreference: String = "1 Adult, Economy"): SavedLocationProfile =
        SavedLocationProfile(
            city = city,
            pincode = pincode,
            addressLabel = if (addressLine.isNotBlank()) "$label ($addressLine)" else label,
            flightPreference = flightPreference
        )
}

/**
 * Pure-Kotlin JSON codec for persisting multiple [SavedAddressEntry] records
 * inside DataStore without relying on Android stubbed org.json in JVM tests.
 */
object SavedAddressCodec {
    fun encode(entries: List<SavedAddressEntry>): String {
        val sb = StringBuilder()
        sb.append('[')
        entries.forEachIndexed { idx, e ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            sb.append("\"id\":").append(jsonStr(e.id)).append(',')
            sb.append("\"label\":").append(jsonStr(e.label)).append(',')
            sb.append("\"city\":").append(jsonStr(e.city)).append(',')
            sb.append("\"pincode\":").append(jsonStr(e.pincode)).append(',')
            sb.append("\"addressLine\":").append(jsonStr(e.addressLine)).append(',')
            sb.append("\"isDefault\":").append(e.isDefault)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decode(raw: String): List<SavedAddressEntry> {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("[") || !trimmed.endsWith("]")) return emptyList()
        val objRegex = Regex("""\{([^{}]*)}""")
        return objRegex.findAll(trimmed).mapNotNull { match ->
            val body = match.groupValues[1]
            val id = extractStr(body, "id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val label = extractStr(body, "label").orEmpty().ifBlank { "Address" }
            val city = extractStr(body, "city").orEmpty()
            val pincode = extractStr(body, "pincode").orEmpty()
            val addressLine = extractStr(body, "addressLine").orEmpty()
            val isDefault = Regex(""""isDefault"\s*:\s*(true|false)""")
                .find(body)?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: false
            SavedAddressEntry(
                id = id,
                label = label,
                city = city,
                pincode = pincode,
                addressLine = addressLine,
                isDefault = isDefault
            )
        }.toList()
    }

    private fun extractStr(body: String, key: String): String? {
        val match = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""").find(body) ?: return null
        return match.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")
            .replace("\\t", "\t")
    }

    private fun jsonStr(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch.code < 0x20) {
                    out.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(ch)
                }
            }
        }
        out.append('"')
        return out.toString()
    }
}

/**
 * Locally persisted user search defaults (stored on-device in DataStore) so JarviX
 * can confirm or reuse location/pincode/preferences instead of asking from scratch.
 */
data class SavedLocationProfile(
    val city: String = "",
    val pincode: String = "",
    val addressLabel: String = "",
    val flightPreference: String = "1 Adult, Economy"
) {
    fun hasLocation(): Boolean =
        pincode.isNotBlank() || city.isNotBlank() || addressLabel.isNotBlank()

    fun displayLocation(): String = listOf(addressLabel, city, pincode)
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(", ")
}

sealed interface DecomposeResult {
    data class Ready(val plan: ComparisonTaskPlan) : DecomposeResult
    data class NeedsClarification(
        val originalGoal: String,
        val domain: TaskDomain,
        val missingFields: List<String>,
        val question: String,
        val usedSavedProfile: Boolean = false
    ) : DecomposeResult
}
