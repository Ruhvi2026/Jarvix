package com.example.jarvix.domain.research

/**
 * Lightweight specialist agent that normalizes and validates a platform's extracted
 * pre-payment checkout findings in parallel in the background while the single-screen
 * UI Worker immediately switches to the next platform.
 */
object BackgroundNormalizerAgent {

    fun normalizeFindings(findings: List<ExtractedFinding>): List<ExtractedFinding> {
        return findings.map { f ->
            val cleanFees = f.feesBreakdown?.trim()?.takeIf { it.isNotBlank() }
            val cleanVariant = f.variantOrTiming?.trim()?.takeIf { it.isNotBlank() }
            val autoDiscountInferred = f.itemsSubtotalInr != null && f.priceInr != null && f.priceInr < f.itemsSubtotalInr
            val noteParts = buildList {
                f.extraNote?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
                if (autoDiscountInferred && f.extraNote?.contains("coupon", ignoreCase = true) != true) {
                    add("Auto-applied discount/coupon detected and kept as-is")
                }
            }
            f.copy(
                title = f.title.trim().ifBlank { f.query },
                variantOrTiming = cleanVariant,
                feesBreakdown = cleanFees,
                extraNote = noteParts.joinToString(" • ").ifBlank { null }
            )
        }
    }
}
