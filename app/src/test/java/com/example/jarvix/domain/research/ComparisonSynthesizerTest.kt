package com.example.jarvix.domain.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComparisonSynthesizerTest {

    @Test
    fun buildDeterministicFallbackReport_ranksCheapestAvailableItem() {
        val cell1 = ComparisonCell(0, "Blinkit", "com.grofers.customerapp", null, "Amul Butter 500g")
        val cell2 = ComparisonCell(1, "BigBasket", "com.bigbasket.mobileapp", null, "Amul Butter 500g")
        val cell3 = ComparisonCell(2, "Zepto", "com.zeptoconsumerapp", null, "Amul Butter 500g")
        val plan = ComparisonTaskPlan(
            goal = "Compare Amul Butter",
            domain = TaskDomain.GROCERY_COMPARE,
            cells = listOf(cell1, cell2, cell3),
            evaluationCriteria = "lowest price"
        )
        val results = listOf(
            ComparisonCellResult(
                cell = cell1,
                status = CellExecutionStatus.COMPLETED,
                findings = listOf(ExtractedFinding(0, "Blinkit", "Amul Butter 500g", "Amul Butter", "500 g", 285.0))
            ),
            ComparisonCellResult(
                cell = cell2,
                status = CellExecutionStatus.COMPLETED,
                findings = listOf(ExtractedFinding(1, "BigBasket", "Amul Butter 500g", "Amul Butter", "500 g", 272.0))
            ),
            ComparisonCellResult(
                cell = cell3,
                status = CellExecutionStatus.SKIPPED,
                note = "Login required"
            )
        )

        val report = ComparisonSynthesizer.buildDeterministicFallbackReport(plan, results)
        assertTrue(report.bestOverallRecommendation.contains("BigBasket"))
        assertTrue(report.bestOverallRecommendation.contains("272.0"))
        assertTrue(report.markdownSummary.contains("SKIPPED"))
        assertTrue(report.markdownSummary.contains("₹272.0"))
    }

    @Test
    fun parseSynthesisResponse_extractsBestPickSpokenAndReport() {
        val plan = ComparisonTaskPlan(
            goal = "Flights CCU-DEL",
            domain = TaskDomain.FLIGHT_COMPARE,
            cells = emptyList(),
            evaluationCriteria = "price and timing"
        )
        val raw = """
            BEST_PICK: IndiGo 6E-204 (06:15–08:40 Non-stop, ₹4,520)
            SPOKEN: IndiGo at 6:15 AM is cheapest non-stop at 4520 rupees.
            REPORT:
            | Airline | Time | Price |
            | IndiGo | 06:15–08:40 | ₹4,520 |
        """.trimIndent()

        val report = ComparisonSynthesizer.parseSynthesisResponse(plan, emptyList(), raw)
        assertEquals("IndiGo 6E-204 (06:15–08:40 Non-stop, ₹4,520)", report.bestOverallRecommendation)
        assertTrue(report.spokenSummary.contains("IndiGo"))
        assertTrue(report.markdownSummary.contains("| Airline |"))
    }

    @Test
    fun computePriceDeltas_andBuildMatrixRows_flagLowestAndDeltas() {
        val cell1 = ComparisonCell(0, "Blinkit", "com.grofers.customerapp", null, "milk")
        val cell2 = ComparisonCell(1, "BigBasket", "com.bigbasket.mobileapp", null, "milk")
        val plan = ComparisonTaskPlan("Compare milk", TaskDomain.GROCERY_COMPARE, listOf(cell1, cell2), "lowest price")
        val results = listOf(
            ComparisonCellResult(
                cell = cell1,
                status = CellExecutionStatus.COMPLETED,
                findings = listOf(ExtractedFinding(0, "Blinkit", "milk", "Amul Milk", "1 L", 58.0))
            ),
            ComparisonCellResult(
                cell = cell2,
                status = CellExecutionStatus.COMPLETED,
                findings = listOf(ExtractedFinding(1, "BigBasket", "milk", "Amul Milk", "1 L", 52.0))
            )
        )
        val prev = mapOf(
            ComparisonSynthesizer.priceKey("milk", "Blinkit") to 56.0,
            ComparisonSynthesizer.priceKey("milk", "BigBasket") to 60.0
        )

        val deltas = ComparisonSynthesizer.computePriceDeltas(results, prev)
        assertEquals(2.0, deltas[ComparisonSynthesizer.priceKey("milk", "Blinkit")]!!, 0.01)
        assertEquals(-8.0, deltas[ComparisonSynthesizer.priceKey("milk", "BigBasket")]!!, 0.01)

        val rows = ComparisonSynthesizer.buildMatrixRows(results, deltas)
        assertEquals(2, rows.size)
        assertTrue(rows.first { it.platform == "BigBasket" }.isLowestForQuery)
        assertEquals(-8.0, rows.first { it.platform == "BigBasket" }.priceDeltaInr!!, 0.01)

        val (winner, items) = ComparisonSynthesizer.computeWinnerPlatform(plan, results)
        assertEquals("BigBasket", winner)
        assertEquals(listOf("milk"), items)
    }
}
