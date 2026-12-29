package com.example.jarvix.domain.agent

import com.example.jarvix.domain.guardrails.HardGuardrailEngine
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiElement

data class PrunedScreenTree(
    val compactJson: String,
    val nodeMap: Map<Int, UiElement>,
    val browserUrlCandidate: String?,
    val interactiveCount: Int,
    val totalRawElements: Int,
    val stateHash: String
)

/**
 * Compresses verbose Android Accessibility trees into a compact, deterministic JSON
 * structure optimized for cloud Vision-Language Models while redacting password fields
 * and indexing interactive elements for exact [node_id] targeting.
 */
object NodeTreePruner {

    private const val DEFAULT_MAX_NODES = 90

    private val BROWSER_URL_IDS = listOf(
        "url_bar",
        "search_box_text",
        "mozac_browser_toolbar_url_view",
        "location_bar",
        "address_bar",
        "omnibox"
    )

    fun prune(
        observation: ScreenObservation,
        maxNodes: Int = DEFAULT_MAX_NODES
    ): PrunedScreenTree {
        val nodeMap = linkedMapOf<Int, UiElement>()
        var browserUrlCandidate: String? = null
        val sb = StringBuilder()

        val width = observation.screenWidth.coerceAtLeast(1)
        val height = observation.screenHeight.coerceAtLeast(1)

        val kept = ArrayList<Pair<Int, UiElement>>(minOf(observation.elements.size, maxNodes))
        for (elem in observation.elements) {
            if (browserUrlCandidate == null && isUrlBarNode(elem)) {
                val candidate = elem.text?.trim()?.takeIf { it.isNotBlank() && it != "[REDACTED]" }
                if (candidate != null) {
                    browserUrlCandidate = candidate
                }
            }

            if (!elem.isVisible) continue
            val hasLabel = !elem.text.isNullOrBlank() || !elem.contentDescription.isNullOrBlank()
            val isActionable = elem.isClickable || elem.isEditable || elem.isScrollable || elem.isCheckable
            if (!hasLabel && !isActionable) continue

            val id = kept.size
            if (id >= maxNodes) break
            nodeMap[id] = elem
            kept.add(id to elem)
        }

        sb.append('{')
        sb.append("\"pkg\":").append(jsonStr(observation.packageName ?: "unknown")).append(',')
        if (!observation.activityName.isNullOrBlank()) {
            sb.append("\"act\":").append(jsonStr(observation.activityName.substringAfterLast('.'))).append(',')
        }
        if (browserUrlCandidate != null) {
            sb.append("\"url\":").append(jsonStr(browserUrlCandidate)).append(',')
        }
        sb.append("\"size\":[").append(width).append(',').append(height).append("],")
        sb.append("\"nodes\":[")

        kept.forEachIndexed { idx, (id, elem) ->
            if (idx > 0) sb.append(',')
            val safeText = when {
                elem.isPassword -> "[REDACTED]"
                else -> HardGuardrailEngine.redactSensitiveText(elem.text, false, 0)
            }?.take(120)
            val safeDesc = when {
                elem.isPassword -> "[REDACTED]"
                else -> HardGuardrailEngine.redactSensitiveText(elem.contentDescription, false, 0)
            }?.take(120)
            val shortResId = elem.viewIdResourceName?.substringAfterLast(":id/")?.take(60)

            val x1 = ((elem.bounds.left.toFloat() / width) * 1000f).toInt().coerceIn(0, 1000)
            val y1 = ((elem.bounds.top.toFloat() / height) * 1000f).toInt().coerceIn(0, 1000)
            val x2 = ((elem.bounds.right.toFloat() / width) * 1000f).toInt().coerceIn(0, 1000)
            val y2 = ((elem.bounds.bottom.toFloat() / height) * 1000f).toInt().coerceIn(0, 1000)

            sb.append('{')
            sb.append("\"id\":").append(id)
            elem.role?.let { sb.append(",\"role\":").append(jsonStr(it)) }
            if (!safeText.isNullOrBlank()) sb.append(",\"text\":").append(jsonStr(safeText))
            if (!safeDesc.isNullOrBlank() && safeDesc != safeText) sb.append(",\"desc\":").append(jsonStr(safeDesc))
            if (!shortResId.isNullOrBlank()) sb.append(",\"rid\":").append(jsonStr(shortResId))
            sb.append(",\"b\":[").append(x1).append(',').append(y1).append(',').append(x2).append(',').append(y2).append(']')

            val flags = buildList {
                if (elem.isClickable) add("click")
                if (elem.isEditable) add("edit")
                if (elem.isScrollable) add("scroll")
                if (elem.isCheckable) add(if (elem.isChecked) "checked" else "unchecked")
                if (elem.isFocused) add("focus")
                if (!elem.isEnabled) add("disabled")
            }
            if (flags.isNotEmpty()) {
                sb.append(",\"f\":[")
                flags.forEachIndexed { fIdx, f ->
                    if (fIdx > 0) sb.append(',')
                    sb.append(jsonStr(f))
                }
                sb.append(']')
            }
            sb.append('}')
        }

        sb.append("]}")

        return PrunedScreenTree(
            compactJson = sb.toString(),
            nodeMap = nodeMap,
            browserUrlCandidate = browserUrlCandidate,
            interactiveCount = kept.count { (_, e) -> e.isClickable || e.isEditable || e.isScrollable },
            totalRawElements = observation.elements.size,
            stateHash = observation.computeFingerprint()
        )
    }

    private fun isUrlBarNode(elem: UiElement): Boolean {
        val rid = elem.viewIdResourceName?.lowercase() ?: return false
        return BROWSER_URL_IDS.any { rid.contains(it) }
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
