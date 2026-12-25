package com.example.jarvix.domain.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundNormalizerAgentTest {

    @Test
    fun normalize_infersAutoAppliedDiscountWhenFinalLowerThanSubtotal() {
        val raw = listOf(
            ExtractedFinding(
                cellIndex = 0,
                platform = "Zepto",
                query = "Milk, Bread",
                title = "  Zepto Basket  ",
                priceInr = 120.0,
                itemsSubtotalInr = 135.0,
                feesBreakdown = "  Delivery ₹0  ",
                extraNote = null
            )
        )

        val normalized = BackgroundNormalizerAgent.normalizeFindings(raw)
        assertEquals(1, normalized.size)
        assertEquals("Zepto Basket", normalized[0].title)
        assertEquals("Delivery ₹0", normalized[0].feesBreakdown)
        assertTrue(normalized[0].extraNote.orEmpty().contains("Auto-applied discount"))
    }
}
