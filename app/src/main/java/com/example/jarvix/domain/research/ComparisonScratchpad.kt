package com.example.jarvix.domain.research

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Thread-safe working memory holding structured extracted prices, pack variants,
 * flight timings, and cell statuses across multiple apps and web pages.
 */
class ComparisonScratchpad(private val plan: ComparisonTaskPlan) {

    private val resultsLock = Any()
    private val resultsByCellIndex = linkedMapOf<Int, ComparisonCellResult>()
    private val allFindings = CopyOnWriteArrayList<ExtractedFinding>()

    init {
        plan.cells.forEach { cell ->
            resultsByCellIndex[cell.cellIndex] = ComparisonCellResult(
                cell = cell,
                status = CellExecutionStatus.PENDING
            )
        }
    }

    fun markRunning(cellIndex: Int) {
        synchronized(resultsLock) {
            val cur = resultsByCellIndex[cellIndex] ?: return
            resultsByCellIndex[cellIndex] = cur.copy(status = CellExecutionStatus.RUNNING)
        }
    }

    fun addFinding(finding: ExtractedFinding) {
        allFindings.add(finding)
        synchronized(resultsLock) {
            val cur = resultsByCellIndex[finding.cellIndex] ?: return
            resultsByCellIndex[finding.cellIndex] = cur.copy(findings = cur.findings + finding)
        }
    }

    fun markFinished(cellIndex: Int, status: CellExecutionStatus, note: String? = null) {
        synchronized(resultsLock) {
            val cur = resultsByCellIndex[cellIndex] ?: return
            resultsByCellIndex[cellIndex] = cur.copy(status = status, note = note)
        }
    }

    fun getCellResults(): List<ComparisonCellResult> = synchronized(resultsLock) {
        resultsByCellIndex.values.toList()
    }

    fun getAllFindings(): List<ExtractedFinding> = allFindings.toList()

    fun getFindingsForCell(cellIndex: Int): List<ExtractedFinding> = synchronized(resultsLock) {
        resultsByCellIndex[cellIndex]?.findings.orEmpty()
    }

    /**
     * Compact, deterministic JSON summary fed to [ComparisonSynthesizer].
     */
    fun toCompactJson(): String {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"goal\":").append(jsonStr(plan.goal)).append(',')
        sb.append("\"domain\":").append(jsonStr(plan.domain.name)).append(',')
        sb.append("\"criteria\":").append(jsonStr(plan.evaluationCriteria)).append(',')
        sb.append("\"cells\":[")
        getCellResults().forEachIndexed { idx, cellRes ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            sb.append("\"platform\":").append(jsonStr(cellRes.cell.platformName)).append(',')
            sb.append("\"query\":").append(jsonStr(cellRes.cell.query)).append(',')
            sb.append("\"status\":").append(jsonStr(cellRes.status.name))
            if (!cellRes.note.isNullOrBlank()) {
                sb.append(",\"note\":").append(jsonStr(cellRes.note))
            }
            sb.append(",\"findings\":[")
            cellRes.findings.forEachIndexed { fIdx, f ->
                if (fIdx > 0) sb.append(',')
                sb.append('{')
                sb.append("\"title\":").append(jsonStr(f.title))
                if (!f.variantOrTiming.isNullOrBlank()) {
                    sb.append(",\"variant_or_timing\":").append(jsonStr(f.variantOrTiming))
                }
                if (f.priceInr != null) {
                    sb.append(",\"price_inr\":").append(f.priceInr)
                }
                if (f.itemsSubtotalInr != null) {
                    sb.append(",\"items_subtotal_inr\":").append(f.itemsSubtotalInr)
                }
                if (!f.feesBreakdown.isNullOrBlank()) {
                    sb.append(",\"fees\":").append(jsonStr(f.feesBreakdown))
                }
                if (!f.extraNote.isNullOrBlank()) {
                    sb.append(",\"extra\":").append(jsonStr(f.extraNote))
                }
                sb.append(",\"available\":").append(f.available)
                sb.append('}')
            }
            sb.append("]}")
        }
        sb.append("]}")
        return sb.toString()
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
