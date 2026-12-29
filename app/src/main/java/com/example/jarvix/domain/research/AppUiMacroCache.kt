package com.example.jarvix.domain.research

import com.example.jarvix.data.repository.MemoryRepository
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.execution.GuardedActionDispatcher
import com.example.jarvix.domain.execution.GuardedDispatchOutcome
import com.example.jarvix.domain.guardrails.ActionSafetyGate
import com.example.jarvix.domain.guardrails.SafetyContext
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.delay

data class SearchMacro(
    val packageName: String,
    val searchButtonRid: String? = null,
    val searchButtonText: String? = null,
    val inputRid: String? = null,
    val successCount: Int = 1,
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Caches learned per-app search bar selectors in Room's ProceduralMemoryDao so repeated
 * Blinkit/Zepto/BigBasket/Travel searches open & type immediately with 0 extra LLM calls.
 */
class AppUiMacroCache(
    private val memoryRepository: MemoryRepository? = null
) {
    private val inMemoryCache = LinkedHashMap<String, SearchMacro>()

    suspend fun getMacro(packageName: String): SearchMacro? {
        val key = packageName.lowercase().trim()
        if (key.isBlank()) return null
        inMemoryCache[key]?.let { return it }
        val entity = memoryRepository?.getProceduralSkillByName(skillKey(key)) ?: return null
        return decode(entity.steps)?.also { inMemoryCache[key] = it }
    }

    suspend fun recordMacro(
        packageName: String,
        searchButtonRid: String? = null,
        searchButtonText: String? = null,
        inputRid: String? = null
    ) {
        val key = packageName.lowercase().trim()
        if (key.isBlank()) return
        if (searchButtonRid.isNullOrBlank() && searchButtonText.isNullOrBlank() && inputRid.isNullOrBlank()) return

        val existing = getMacro(key)
        val merged = SearchMacro(
            packageName = key,
            searchButtonRid = searchButtonRid?.takeIf { it.isNotBlank() } ?: existing?.searchButtonRid,
            searchButtonText = searchButtonText?.takeIf { it.isNotBlank() } ?: existing?.searchButtonText,
            inputRid = inputRid?.takeIf { it.isNotBlank() } ?: existing?.inputRid,
            successCount = (existing?.successCount ?: 0) + 1,
            updatedAtMs = System.currentTimeMillis()
        )
        inMemoryCache[key] = merged
        memoryRepository?.upsertProceduralSkill(skillKey(key), encode(merged))
    }

    /**
     * Attempts a zero-LLM fast search using the cached [SearchMacro] when the selector
     * matches a visible node on the live [ScreenObservation], gated via [GuardedActionDispatcher].
     */
    suspend fun tryExecuteCachedSearch(
        controller: DeviceController,
        macro: SearchMacro,
        query: String,
        safetyGate: ActionSafetyGate = ActionSafetyGate(),
        liveForegroundPackageProvider: () -> String? = { null }
    ): Boolean {
        val obs: ScreenObservation = try {
            controller.observeScreen()
        } catch (_: Exception) {
            return false
        }
        val searchNode = obs.elements.firstOrNull { elem ->
            elem.isVisible && elem.isEnabled && (
                (!macro.searchButtonRid.isNullOrBlank() &&
                    elem.viewIdResourceName?.contains(macro.searchButtonRid, ignoreCase = true) == true) ||
                    (!macro.searchButtonText.isNullOrBlank() &&
                        (elem.text?.contains(macro.searchButtonText, ignoreCase = true) == true ||
                            elem.contentDescription?.contains(macro.searchButtonText, ignoreCase = true) == true))
                )
        } ?: return false

        val dispatcher = GuardedActionDispatcher(safetyGate)
        val tapTarget = UiTarget(
            text = searchNode.text,
            contentDescription = searchNode.contentDescription,
            viewIdResourceName = searchNode.viewIdResourceName,
            bounds = searchNode.bounds
        )
        val tapOutcome = dispatcher.dispatch(
            controller = controller,
            action = UIAction.Tap(tapTarget),
            targetElement = searchNode,
            context = SafetyContext(
                foregroundPackage = liveForegroundPackageProvider() ?: obs.packageName,
                observation = obs,
                strictConfirmation = true
            )
        )
        if (tapOutcome !is GuardedDispatchOutcome.Executed ||
            tapOutcome.result.status != ExecutionState.COMPLETED
        ) {
            return false
        }

        delay(450L)
        val postObs = try {
            controller.observeScreen()
        } catch (_: Exception) {
            obs
        }
        val inputTarget = UiTarget(viewIdResourceName = macro.inputRid)
        val typeOutcome = dispatcher.dispatch(
            controller = controller,
            action = UIAction.InputText(query, inputTarget, submit = true),
            context = SafetyContext(
                foregroundPackage = liveForegroundPackageProvider() ?: postObs.packageName,
                observation = postObs,
                strictConfirmation = true
            )
        )
        return typeOutcome is GuardedDispatchOutcome.Executed &&
            typeOutcome.result.status == ExecutionState.COMPLETED
    }

    companion object {
        private const val SKILL_PREFIX = "ui_search_macro::"

        fun skillKey(packageName: String): String = "$SKILL_PREFIX${packageName.lowercase().trim()}"

        internal fun encode(macro: SearchMacro): String {
            fun q(s: String?) = if (s == null) "null" else "\"${s.replace("\\", "\\\\").replace("\"", "\\\"")}\""
            return """{"pkg":${q(macro.packageName)},"sRid":${q(macro.searchButtonRid)},"sTxt":${q(macro.searchButtonText)},"iRid":${q(macro.inputRid)},"n":${macro.successCount},"t":${macro.updatedAtMs}}"""
        }

        internal fun decode(json: String): SearchMacro? {
            fun str(key: String): String? {
                val m = Regex(""""${Regex.escape(key)}"\s*:\s*(null|"((?:\\.|[^"\\])*)")""").find(json) ?: return null
                return if (m.groupValues[1] == "null") null else m.groupValues[2].replace("\\\"", "\"").replace("\\\\", "\\")
            }
            fun lng(key: String): Long? = Regex(""""${Regex.escape(key)}"\s*:\s*(\d+)""").find(json)?.groupValues?.get(1)?.toLongOrNull()

            val pkg = str("pkg")?.takeIf { it.isNotBlank() } ?: return null
            return SearchMacro(
                packageName = pkg,
                searchButtonRid = str("sRid"),
                searchButtonText = str("sTxt"),
                inputRid = str("iRid"),
                successCount = (lng("n") ?: 1L).toInt(),
                updatedAtMs = lng("t") ?: 0L
            )
        }
    }
}
