package com.example.jarvix.domain.research

import com.example.jarvix.device.app.AppResolver
import com.example.jarvix.device.capture.ScreenCaptureCoordinator
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.agent.AgentOperationMode
import com.example.jarvix.domain.agent.AgentPauseReason
import com.example.jarvix.domain.agent.AgentStepUpdate
import com.example.jarvix.domain.agent.PauseResolution
import com.example.jarvix.domain.agent.PhoneUseAgentLoop
import com.example.jarvix.domain.execution.GuardedActionDispatcher
import com.example.jarvix.domain.execution.GuardedDispatchOutcome
import com.example.jarvix.domain.guardrails.ActionSafetyGate
import com.example.jarvix.domain.guardrails.HardGuardrailEngine
import com.example.jarvix.domain.guardrails.SafetyContext
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.overlay.NoOpOverlayController
import com.example.jarvix.domain.overlay.OverlayController
import com.example.jarvix.domain.provider.LlmProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

data class ComparisonProgressUpdate(
    val cellIndex: Int,
    val totalCells: Int,
    val platformName: String,
    val query: String,
    val label: String,
    val stepUpdate: AgentStepUpdate? = null
)

/**
 * Executes a decomposed [ComparisonTaskPlan] cell-by-cell across installed apps
 * (or Chrome web fallback URLs when an app is missing), stores extracted prices/timings
 * in [ComparisonScratchpad], isolates stuck/skipped apps, and synthesizes a final [ComparisonReport].
 */
class ComparisonSubAgentRunner(
    private val guardrailEngine: HardGuardrailEngine = HardGuardrailEngine(),
    private val captureCoordinator: ScreenCaptureCoordinator = ScreenCaptureCoordinator(),
    private val overlayController: OverlayController = NoOpOverlayController,
    private val perCellMaxSteps: Int = DEFAULT_STEPS_PER_CELL,
    private val liveForegroundPackageProvider: () -> String? = { null },
    private val macroCache: AppUiMacroCache? = null,
    private val actionSafetyGate: ActionSafetyGate = ActionSafetyGate(guardrailEngine)
) {
    private val guardedDispatcher = GuardedActionDispatcher(actionSafetyGate)

    @Volatile
    private var activeCellLoop: PhoneUseAgentLoop? = null

    fun resolvePause(resolution: PauseResolution) {
        activeCellLoop?.resolvePause(resolution)
    }

    suspend fun run(
        goal: String,
        controller: DeviceController,
        llmProvider: LlmProvider,
        modelName: String?,
        appResolver: AppResolver?,
        strictConfirmation: Boolean = true,
        onProgress: (ComparisonProgressUpdate) -> Unit = {}
    ): ComparisonReport {
        val plan = ComplexTaskDecomposer.decompose(goal, llmProvider, modelName, appResolver)
        return runPlan(
            plan = plan,
            controller = controller,
            llmProvider = llmProvider,
            modelName = modelName,
            appResolver = appResolver,
            strictConfirmation = strictConfirmation,
            onProgress = onProgress
        )
    }

    suspend fun runPlan(
        plan: ComparisonTaskPlan,
        controller: DeviceController,
        llmProvider: LlmProvider,
        modelName: String?,
        appResolver: AppResolver?,
        strictConfirmation: Boolean = true,
        previousBestPrices: Map<String, Double> = emptyMap(),
        onProgress: (ComparisonProgressUpdate) -> Unit = {}
    ): ComparisonReport {
        val scratchpad = ComparisonScratchpad(plan)
        val total = plan.cells.size
        val isPrePayment = plan.strategy == ComparisonStrategy.PRE_PAYMENT_CHECKOUT
        val effectiveMaxSteps = if (isPrePayment) maxOf(perCellMaxSteps, DEFAULT_PRE_PAYMENT_STEPS_PER_PLATFORM) else perCellMaxSteps
        val normalizerJobs = mutableListOf<Deferred<Unit>>()
        var cancelledAll = false

        try {
            coroutineScope {
            for (cell in plan.cells) {
                val cellNum = cell.cellIndex + 1
                val progressLabel = "${cell.platformName} ($cellNum/$total): ${cell.query.take(28)}"
                scratchpad.markRunning(cell.cellIndex)
                overlayController.showFloatingPill(progressLabel, AgentOperationMode.DRIVE, isPaused = false)
                onProgress(
                    ComparisonProgressUpdate(
                        cellIndex = cell.cellIndex,
                        totalCells = total,
                        platformName = cell.platformName,
                        query = cell.query,
                        label = progressLabel
                    )
                )

                // Launch target app if installed, otherwise open Chrome web fallback URL
                val launched = launchPlatform(cell, controller)
                if (!launched) {
                    scratchpad.markFinished(
                        cell.cellIndex,
                        CellExecutionStatus.UNAVAILABLE,
                        "Could not open ${cell.platformName} app or web fallback."
                    )
                    continue
                }
                delay(LAUNCH_SETTLE_MS)

                // Fast-path: reuse cached per-app search macro (0 LLM calls to open search & type)
                val cachedPkg = cell.resolvedPackage
                var usedMacro = false
                if (!cachedPkg.isNullOrBlank() && macroCache != null) {
                    val macro = macroCache.getMacro(cachedPkg)
                    if (macro != null && macroCache.tryExecuteCachedSearch(
                            controller = controller,
                            macro = macro,
                            query = cell.query,
                            safetyGate = actionSafetyGate,
                            liveForegroundPackageProvider = liveForegroundPackageProvider
                        )
                    ) {
                        usedMacro = true
                        delay(700L)
                    }
                }

                val subLoop = PhoneUseAgentLoop(
                    guardrailEngine = guardrailEngine,
                    captureCoordinator = captureCoordinator,
                    overlayController = overlayController,
                    maxSteps = effectiveMaxSteps,
                    liveForegroundPackageProvider = liveForegroundPackageProvider
                )
                activeCellLoop = subLoop

                val subGoal = if (isPrePayment) {
                    "On ${cell.platformName}, reach the Pre-Payment Order Summary for '${cell.query}' and record final payable total with fees (NO manual coupons/card offers; keep auto-applied promos)."
                } else {
                    "Find '${cell.query}' on ${cell.platformName} and record price, variant/timing, and availability."
                }
                val extraRules = buildString {
                    if (isPrePayment) {
                        appendLine("PRE-PAYMENT CHECKOUT COMPARISON for: '${cell.query}' on '${cell.platformName}'.")
                        appendLine("1. If signed out / login wall appears, emit 'login_wall' with can_try_guest=true immediately.")
                        appendLine("2. If old items already exist in the cart before adding requested items, emit 'old_cart_found' immediately so user chooses Clear vs Keep.")
                        appendLine("3. Add the requested item(s) to cart (or select flight -> Review/Fare Summary). You MAY tap 'View Cart', 'Checkout', 'Proceed to Checkout', 'Review Order'.")
                        appendLine("4. Keep any auto-applied coupon as-is. NEVER tap manual 'Apply Coupon', 'Bank Offer', or 'Card Offer' buttons.")
                        appendLine("5. Record subtotal, fees (delivery/handling/convenience/taxes), and FINAL payable total via 'record_finding' with done_subtask=true.")
                        appendLine("6. STOP BEFORE tapping 'Proceed to Pay', 'Pay Now', 'Place Order', or entering any card/CVV/UPI PIN.")
                    } else {
                        appendLine("You are gathering READ-ONLY comparison data for: '${cell.query}' on '${cell.platformName}'.")
                        if (usedMacro) {
                            appendLine("Search query '${cell.query}' was already typed via cached UI macro. Read visible results directly if shown.")
                        }
                        appendLine("As soon as you see price/variant/timing in the search results, emit action 'record_finding' with done_subtask=true.")
                        appendLine("NEVER tap Buy Now, Pay, or Place Order.")
                    }
                    if (plan.domain == TaskDomain.FLIGHT_COMPARE) {
                        appendLine("CRITICAL FLIGHT SEARCH RULE: Flight 'From' and 'To' fields are usually auto-suggest dropdowns. You MUST type the city using 'type_text' (submit=false), WAIT for the dropdown to appear in the next step, and explicitly tap the city name in the dropdown list. Do NOT type the 'To' city while the 'From' dropdown is still open. Date selection requires tapping the date field and explicitly selecting a day in the calendar grid.")
                        appendLine("For flights, include airline, departure-arrival time, duration, stops in 'variant', taxes/convenience fee in 'fees', and numeric INR final fare in 'price'.")
                    } else {
                        appendLine("For groceries/products, include pack size/weight in 'variant', delivery/handling fees in 'fees', item subtotal in 'subtotal', and numeric INR final total in 'price'.")
                    }
                }

                var recordedCount = 0
                val rawFindingsForCell = mutableListOf<ExtractedFinding>()
                val res = subLoop.run(
                    goal = subGoal,
                    controller = controller,
                    llmProvider = llmProvider,
                    modelName = modelName,
                    mode = AgentOperationMode.DRIVE,
                    appResolver = appResolver,
                    strictConfirmation = strictConfirmation,
                    extraInstructions = extraRules,
                    hideOverlayOnExit = false,
                    allowPrePaymentReview = isPrePayment,
                    blockManualCoupons = true,
                    onFindingRecorded = { rf ->
                        recordedCount++
                        val ef = ExtractedFinding(
                            cellIndex = cell.cellIndex,
                            platform = cell.platformName,
                            query = cell.query,
                            title = rf.title,
                            variantOrTiming = rf.variantOrTiming,
                            priceInr = rf.priceInr,
                            itemsSubtotalInr = rf.itemsSubtotalInr,
                            feesBreakdown = rf.feesBreakdown,
                            extraNote = rf.extraNote,
                            available = rf.available
                        )
                        rawFindingsForCell.add(ef)
                    }
                ) { stepUpdate ->
                    onProgress(
                        ComparisonProgressUpdate(
                            cellIndex = cell.cellIndex,
                            totalCells = total,
                            platformName = cell.platformName,
                            query = cell.query,
                            label = progressLabel,
                            stepUpdate = stepUpdate
                        )
                    )
                }
                activeCellLoop = null

                // Parallel Background Normalizer Agent validates & cleans this platform's findings
                // while the single-screen UI Worker immediately proceeds to the next platform.
                if (rawFindingsForCell.isNotEmpty()) {
                    val snapshot = rawFindingsForCell.toList()
                    val job = async(Dispatchers.Default) {
                        BackgroundNormalizerAgent.normalizeFindings(snapshot).forEach { normalized ->
                            scratchpad.addFinding(normalized)
                        }
                    }
                    normalizerJobs.add(job)
                }

                when (res.finalState) {
                    ExecutionState.CANCELLED -> {
                        scratchpad.markFinished(cell.cellIndex, CellExecutionStatus.SKIPPED, "Stopped by user.")
                        cancelledAll = true
                        break
                    }
                    ExecutionState.COMPLETED -> {
                        val st = if (recordedCount > 0) CellExecutionStatus.COMPLETED else CellExecutionStatus.UNAVAILABLE
                        scratchpad.markFinished(cell.cellIndex, st, res.summary)
                    }
                    ExecutionState.PARTIAL -> {
                        val status = if (res.pauseReason == AgentPauseReason.BANKING_BLOCKED ||
                            res.pauseReason == AgentPauseReason.CAPTCHA_HANDOVER ||
                            res.pauseReason == AgentPauseReason.LOGIN_CHOICE ||
                            res.pauseReason == AgentPauseReason.LOGIN_REQUIRED_BLOCKED ||
                            res.pauseReason == AgentPauseReason.EXISTING_CART_DECISION
                        ) {
                            CellExecutionStatus.SKIPPED
                        } else if (recordedCount > 0) {
                            CellExecutionStatus.COMPLETED
                        } else {
                            CellExecutionStatus.UNAVAILABLE
                        }
                        scratchpad.markFinished(cell.cellIndex, status, res.summary)
                    }
                    else -> {
                        scratchpad.markFinished(cell.cellIndex, CellExecutionStatus.FAILED, res.summary)
                    }
                }
            }
            normalizerJobs.awaitAll()
            }

            if (cancelledAll) {
                return ComparisonSynthesizer.buildDeterministicFallbackReport(plan, scratchpad.getCellResults())
                    .copy(
                        spokenSummary = "Comparison stopped by user.",
                        bestOverallRecommendation = "Comparison cancelled before finishing all platforms."
                    )
            }

            overlayController.showFloatingPill("Summarizing results...", AgentOperationMode.DRIVE, isPaused = false)
            return ComparisonSynthesizer.synthesize(plan, scratchpad, llmProvider, modelName, previousBestPrices)
        } catch (e: CancellationException) {
            throw e
        } finally {
            activeCellLoop = null
            overlayController.hideAll()
        }
    }

    private suspend fun launchPlatform(cell: ComparisonCell, controller: DeviceController): Boolean {
        val pkg = cell.resolvedPackage
        if (!pkg.isNullOrBlank()) {
            val appOutcome = guardedDispatcher.dispatch(
                controller = controller,
                action = UIAction.LaunchTarget(pkg),
                context = SafetyContext(foregroundPackage = liveForegroundPackageProvider())
            )
            if (appOutcome is GuardedDispatchOutcome.Executed &&
                appOutcome.result.status == ExecutionState.COMPLETED
            ) {
                return true
            }
        }
        val url = cell.fallbackSearchUrl
        if (!url.isNullOrBlank()) {
            val webOutcome = guardedDispatcher.dispatch(
                controller = controller,
                action = UIAction.OpenWebUrl(url),
                context = SafetyContext(
                    foregroundPackage = liveForegroundPackageProvider(),
                    browserUrlCandidate = url
                )
            )
            if (webOutcome is GuardedDispatchOutcome.Executed &&
                webOutcome.result.status == ExecutionState.COMPLETED
            ) {
                return true
            }
        }
        return false
    }

    companion object {
        const val DEFAULT_STEPS_PER_CELL = 10
        const val DEFAULT_PRE_PAYMENT_STEPS_PER_PLATFORM = 25
        private const val LAUNCH_SETTLE_MS = 900L
    }
}
