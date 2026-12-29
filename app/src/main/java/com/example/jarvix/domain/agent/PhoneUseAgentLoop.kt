package com.example.jarvix.domain.agent

import com.example.jarvix.device.app.AppResolver
import com.example.jarvix.device.capture.ScreenCaptureCoordinator
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.execution.GuardedActionDispatcher
import com.example.jarvix.domain.execution.GuardedDispatchOutcome
import com.example.jarvix.domain.guardrails.ActionSafetyGate
import com.example.jarvix.domain.guardrails.GuardrailVerdict
import com.example.jarvix.domain.guardrails.HardGuardrailEngine
import com.example.jarvix.domain.guardrails.SafetyContext
import com.example.jarvix.domain.guardrails.SafetyGateDecision
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiElement
import com.example.jarvix.domain.overlay.NoOpOverlayController
import com.example.jarvix.domain.overlay.OverlayController
import com.example.jarvix.domain.planner.LlmAgentPlanner
import com.example.jarvix.domain.planner.UiStepDecision
import com.example.jarvix.domain.provider.LlmImage
import com.example.jarvix.domain.provider.LlmProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

enum class PauseResolution {
    RESUME,
    SECONDARY_OPTION,
    SKIP_CELL,
    CANCEL
}

data class AgentStepUpdate(
    val state: ExecutionState,
    val stepIndex: Int,
    val maxSteps: Int,
    val statusText: String,
    val pauseReason: AgentPauseReason = AgentPauseReason.NONE,
    val pendingMessage: String? = null,
    val guideHint: GuideOverlayHint? = null,
    val logLine: String? = null
)

data class AgentRunResult(
    val finalState: ExecutionState,
    val summary: String,
    val pauseReason: AgentPauseReason = AgentPauseReason.NONE
)

/**
 * Closed-loop online Phone-Use agent orchestrating:
 * Observe -> Hard Guardrail Check -> Cloud VLM/UI-Tree Decision -> Risk/Mode Gate -> Act -> Verify -> Recover.
 */
class PhoneUseAgentLoop(
    private val guardrailEngine: HardGuardrailEngine = HardGuardrailEngine(),
    private val captureCoordinator: ScreenCaptureCoordinator = ScreenCaptureCoordinator(),
    private val overlayController: OverlayController = NoOpOverlayController,
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
    private val liveForegroundPackageProvider: () -> String? = { null },
    private val safetyGate: ActionSafetyGate = ActionSafetyGate(guardrailEngine)
) {
    private val guardedDispatcher = GuardedActionDispatcher(safetyGate)

    @Volatile
    private var activePauseDeferred: CompletableDeferred<PauseResolution>? = null

    fun resolvePause(resolution: PauseResolution) {
        activePauseDeferred?.complete(resolution)
    }

    suspend fun run(
        goal: String,
        controller: DeviceController,
        llmProvider: LlmProvider,
        modelName: String?,
        mode: AgentOperationMode,
        appResolver: AppResolver?,
        strictConfirmation: Boolean = true,
        extraInstructions: String? = null,
        hideOverlayOnExit: Boolean = true,
        allowPrePaymentReview: Boolean = false,
        blockManualCoupons: Boolean = false,
        onFindingRecorded: ((UIAction.RecordFinding) -> Unit)? = null,
        onUpdate: (AgentStepUpdate) -> Unit
    ): AgentRunResult {
        val history = mutableListOf<String>()
        val dynamicNotes = mutableListOf<String>()
        var forceScreenshotNext = false
        var lastStateHash: String? = null
        var consecutiveNoChangeCount = 0
        var guestAttempted = false

        overlayController.showFloatingPill("Starting (${mode.label})...", mode, isPaused = false)

        try {
            for (step in 1..maxSteps) {
                onUpdate(
                    AgentStepUpdate(
                        state = ExecutionState.UNDERSTANDING,
                        stepIndex = step,
                        maxSteps = maxSteps,
                        statusText = "Step $step/$maxSteps: Observing screen..."
                    )
                )
                overlayController.showFloatingPill("Step $step: Observing", mode, isPaused = false)

                val obs = controller.observeScreen()
                if (obs.errorCode == ErrorCode.OBSERVATION_UNAVAILABLE && obs.elements.isEmpty()) {
                    return AgentRunResult(
                        finalState = ExecutionState.FAILED,
                        summary = "Screen observation unavailable. Ensure Accessibility Service is enabled."
                    )
                }

                val pruned = NodeTreePruner.prune(obs)
                when (val screenVerdict = guardrailEngine.evaluateScreen(obs, pruned.browserUrlCandidate)) {
                    is GuardrailVerdict.HardPause -> {
                        val res = awaitUserPause(
                            state = ExecutionState.HARD_PAUSED,
                            reason = screenVerdict.reason,
                            title = "Protected Screen — Paused",
                            message = screenVerdict.message,
                            primaryLabel = "Resume",
                            step = step,
                            mode = mode,
                            onUpdate = onUpdate
                        )
                        if (res == PauseResolution.CANCEL) {
                            return AgentRunResult(ExecutionState.CANCELLED, "Stopped on protected screen.", screenVerdict.reason)
                        }
                        if (res == PauseResolution.SKIP_CELL) {
                            return AgentRunResult(ExecutionState.PARTIAL, "Skipped protected screen.", screenVerdict.reason)
                        }
                        continue
                    }
                    is GuardrailVerdict.HandoverUser -> {
                        val res = awaitUserPause(
                            state = ExecutionState.HANDOVER_USER,
                            reason = AgentPauseReason.CAPTCHA_HANDOVER,
                            title = "Manual Action Required",
                            message = screenVerdict.message,
                            primaryLabel = "Continue",
                            step = step,
                            mode = mode,
                            onUpdate = onUpdate
                        )
                        if (res == PauseResolution.CANCEL) {
                            return AgentRunResult(ExecutionState.CANCELLED, "Cancelled during handover.", AgentPauseReason.CAPTCHA_HANDOVER)
                        }
                        if (res == PauseResolution.SKIP_CELL) {
                            return AgentRunResult(ExecutionState.PARTIAL, "Skipped app during handover.", AgentPauseReason.CAPTCHA_HANDOVER)
                        }
                        continue
                    }
                    else -> Unit
                }

                // Decide if we need a visual screenshot attachment
                val shouldAttachImage = forceScreenshotNext ||
                    pruned.interactiveCount < MIN_INTERACTIVE_FOR_TREE_ONLY ||
                    consecutiveNoChangeCount >= 2
                forceScreenshotNext = false

                var attachedImage: LlmImage? = null
                var captureSkipReason: String? = null
                if (shouldAttachImage) {
                    val livePkgBeforeCapture = liveForegroundPackageProvider()
                    if (safetyGate.isPackageBlocked(livePkgBeforeCapture)) {
                        val res = awaitUserPause(
                            state = ExecutionState.HARD_PAUSED,
                            reason = AgentPauseReason.BANKING_BLOCKED,
                            title = "Protected Screen — Paused",
                            message = "Protected banking, UPI, or security app ($livePkgBeforeCapture) entered foreground. Capture skipped.",
                            primaryLabel = "Resume",
                            step = step,
                            mode = mode,
                            onUpdate = onUpdate
                        )
                        if (res == PauseResolution.CANCEL) {
                            return AgentRunResult(ExecutionState.CANCELLED, "Stopped on protected screen.", AgentPauseReason.BANKING_BLOCKED)
                        }
                        continue
                    }
                    when (val cap = captureCoordinator.captureForLlm(controller)) {
                        is ScreenCaptureCoordinator.ImageAttachmentResult.Ready -> {
                            attachedImage = cap.image
                        }
                        is ScreenCaptureCoordinator.ImageAttachmentResult.Unavailable -> {
                            captureSkipReason = "${cap.errorCode}: ${cap.reason}"
                            if (cap.errorCode == ErrorCode.FLAG_SECURE_BLOCKED && pruned.interactiveCount == 0) {
                                val res = awaitUserPause(
                                    state = ExecutionState.HARD_PAUSED,
                                    reason = AgentPauseReason.FLAG_SECURE_BLOCKED,
                                    title = "Protected Screen (FLAG_SECURE)",
                                    message = "This screen blocks screenshots and UI reading. Complete manually, then tap Resume.",
                                    primaryLabel = "Resume",
                                    step = step,
                                    mode = mode,
                                    onUpdate = onUpdate
                                )
                                if (res == PauseResolution.CANCEL) {
                                    return AgentRunResult(ExecutionState.CANCELLED, "Stopped on FLAG_SECURE screen.", AgentPauseReason.FLAG_SECURE_BLOCKED)
                                }
                                continue
                            }
                        }
                    }
                }

                val imageLogSuffix = if (captureSkipReason != null) " (capture unavailable: $captureSkipReason)" else ""
                onUpdate(
                    AgentStepUpdate(
                        state = ExecutionState.PLANNING,
                        stepIndex = step,
                        maxSteps = maxSteps,
                        statusText = "Step $step/$maxSteps: Thinking...",
                        logLine = "Step $step: nodes=${pruned.nodeMap.size}, image=${attachedImage != null}$imageLogSuffix, pkg=${obs.packageName}"
                    )
                )
                overlayController.showFloatingPill("Step $step: Planning", mode, isPaused = false)

                val combinedInstructions = buildString {
                    if (!extraInstructions.isNullOrBlank()) appendLine(extraInstructions)
                    dynamicNotes.forEach { appendLine(it) }
                }.trim().ifBlank { null }

                val decision = LlmAgentPlanner.planNextUiStep(
                    goal = goal,
                    prunedTreeJson = pruned.compactJson,
                    nodeMap = pruned.nodeMap,
                    stepHistory = history,
                    llmProvider = llmProvider,
                    modelName = modelName,
                    screenshot = attachedImage,
                    appResolver = appResolver,
                    extraInstructions = combinedInstructions
                )

                when (decision) {
                    is UiStepDecision.Done -> {
                        return AgentRunResult(ExecutionState.COMPLETED, decision.summary)
                    }
                    is UiStepDecision.Error -> {
                        if (decision.isNetworkError) {
                            val res = awaitUserPause(
                                state = ExecutionState.HARD_PAUSED,
                                reason = AgentPauseReason.NETWORK_LOST,
                                title = "Network / AI Error",
                                message = "${decision.message}. Check internet connection and tap Retry.",
                                primaryLabel = "Retry",
                                step = step,
                                mode = mode,
                                onUpdate = onUpdate
                            )
                            if (res == PauseResolution.CANCEL) {
                                return AgentRunResult(ExecutionState.FAILED, decision.message, AgentPauseReason.NETWORK_LOST)
                            }
                            continue
                        }
                        if (consecutiveNoChangeCount < 2) {
                            consecutiveNoChangeCount++
                            forceScreenshotNext = true
                            history.add("Step $step parse/plan error: ${decision.message}")
                            continue
                        }
                        return AgentRunResult(ExecutionState.FAILED, decision.message)
                    }
                    is UiStepDecision.ExecuteAction -> {
                        val action = decision.action
                        if (action is UIAction.OldCartFound) {
                            val res = awaitUserPause(
                                state = ExecutionState.WAITING_APPROVAL,
                                reason = AgentPauseReason.EXISTING_CART_DECISION,
                                title = "Existing Cart Found",
                                message = "${action.summary}\nDo you want to clear old cart items first, or keep them and proceed?",
                                primaryLabel = "Clear Old Cart",
                                secondaryLabel = "Keep Existing",
                                step = step,
                                mode = mode,
                                onUpdate = onUpdate
                            )
                            when (res) {
                                PauseResolution.RESUME -> {
                                    dynamicNotes.add("USER DECISION: Clear/remove all existing old items from the cart first, then add the requested new items.")
                                    history.add("Step $step: User chose CLEAR OLD CART.")
                                }
                                PauseResolution.SECONDARY_OPTION -> {
                                    dynamicNotes.add("USER DECISION: Keep existing old items in the cart untouched and proceed with adding/comparing new items.")
                                    history.add("Step $step: User chose KEEP EXISTING CART.")
                                }
                                PauseResolution.SKIP_CELL -> return AgentRunResult(ExecutionState.PARTIAL, "Skipped app at cart check.", AgentPauseReason.EXISTING_CART_DECISION)
                                PauseResolution.CANCEL -> return AgentRunResult(ExecutionState.CANCELLED, "Stopped by user.", AgentPauseReason.EXISTING_CART_DECISION)
                            }
                            continue
                        }
                        if (action is UIAction.LoginWall) {
                            if (guestAttempted || !action.canTryGuest) {
                                val res = awaitUserPause(
                                    state = ExecutionState.HANDOVER_USER,
                                    reason = AgentPauseReason.LOGIN_REQUIRED_BLOCKED,
                                    title = "Login Required to Proceed",
                                    message = "${action.message}\nThis app does not allow continuing without login. Please log in manually and tap Continue, or Skip App.",
                                    primaryLabel = "I Logged In",
                                    secondaryLabel = "Skip App",
                                    step = step,
                                    mode = mode,
                                    onUpdate = onUpdate
                                )
                                when (res) {
                                    PauseResolution.RESUME -> {
                                        guestAttempted = false
                                        history.add("Step $step: User logged in and resumed.")
                                    }
                                    PauseResolution.SECONDARY_OPTION,
                                    PauseResolution.SKIP_CELL -> return AgentRunResult(ExecutionState.PARTIAL, "Login required; app skipped.", AgentPauseReason.LOGIN_REQUIRED_BLOCKED)
                                    PauseResolution.CANCEL -> return AgentRunResult(ExecutionState.CANCELLED, "Stopped at login wall.", AgentPauseReason.LOGIN_REQUIRED_BLOCKED)
                                }
                            } else {
                                val res = awaitUserPause(
                                    state = ExecutionState.HANDOVER_USER,
                                    reason = AgentPauseReason.LOGIN_CHOICE,
                                    title = "Login Prompt",
                                    message = "${action.message}\nLog in manually and tap Continue, or tap Without Login to try continuing as guest.",
                                    primaryLabel = "I Logged In",
                                    secondaryLabel = "Without Login",
                                    step = step,
                                    mode = mode,
                                    onUpdate = onUpdate
                                )
                                when (res) {
                                    PauseResolution.RESUME -> {
                                        history.add("Step $step: User logged in manually.")
                                    }
                                    PauseResolution.SECONDARY_OPTION -> {
                                        guestAttempted = true
                                        dynamicNotes.add("USER DECISION: Try to proceed WITHOUT logging in (tap Skip, Close, Not Now, Browse as Guest, or Back). If login blocks again, emit login_wall.")
                                        history.add("Step $step: User chose TRY WITHOUT LOGIN.")
                                    }
                                    PauseResolution.SKIP_CELL -> return AgentRunResult(ExecutionState.PARTIAL, "Skipped app at login.", AgentPauseReason.LOGIN_CHOICE)
                                    PauseResolution.CANCEL -> return AgentRunResult(ExecutionState.CANCELLED, "Stopped at login prompt.", AgentPauseReason.LOGIN_CHOICE)
                                }
                            }
                            continue
                        }
                        if (action is UIAction.RecordFinding) {
                            onFindingRecorded?.invoke(action)
                            history.add("Step $step recorded: ${action.title} (${action.priceInr ?: "n/a"})")
                            if (action.doneSubtask) {
                                return AgentRunResult(ExecutionState.COMPLETED, "Recorded: ${action.title}")
                            }
                            continue
                        }
                        if (action is UIAction.RequestScreenshot && !decision.requiresConfirmation) {
                            forceScreenshotNext = true
                            history.add("Step $step: Requested screenshot (${action.reason})")
                            continue
                        }

                        // Handle ask_confirmation cleanly without dispatching a failing RequestScreenshot action
                        if (action is UIAction.RequestScreenshot && decision.requiresConfirmation) {
                            val res = awaitUserPause(
                                state = ExecutionState.WAITING_APPROVAL,
                                reason = AgentPauseReason.HIGH_RISK_CONFIRM,
                                title = "Approval Required",
                                message = decision.reason,
                                primaryLabel = "Approve",
                                step = step,
                                mode = mode,
                                onUpdate = onUpdate
                            )
                            if (res == PauseResolution.CANCEL) {
                                return AgentRunResult(ExecutionState.CANCELLED, "Action cancelled by user.", AgentPauseReason.HIGH_RISK_CONFIRM)
                            }
                            history.add("Step $step: User confirmed '${decision.reason}'")
                            continue
                        }

                        val safetyDecision = safetyGate.evaluateAction(
                            action = action,
                            targetElement = decision.targetElement,
                            context = SafetyContext(
                                foregroundPackage = liveForegroundPackageProvider() ?: obs.packageName,
                                observation = obs,
                                browserUrlCandidate = pruned.browserUrlCandidate,
                                operationMode = mode,
                                strictConfirmation = strictConfirmation,
                                allowPrePaymentReview = allowPrePaymentReview,
                                blockManualCoupons = blockManualCoupons
                            )
                        )

                        var userConfirmedAction = false
                        when (safetyDecision) {
                            is SafetyGateDecision.DenyAction -> {
                                history.add("Step $step blocked: ${safetyDecision.reason}")
                                continue
                            }
                            is SafetyGateDecision.StopTask -> {
                                val res = awaitUserPause(
                                    state = ExecutionState.HARD_PAUSED,
                                    reason = safetyDecision.reason,
                                    title = if (safetyDecision.reason == AgentPauseReason.PAYMENT_CONFIRM) "Payment Blocked" else "Action Blocked",
                                    message = safetyDecision.message,
                                    primaryLabel = "Resume After Manual Action",
                                    step = step,
                                    mode = mode,
                                    onUpdate = onUpdate
                                )
                                if (res == PauseResolution.CANCEL) {
                                    return AgentRunResult(ExecutionState.CANCELLED, safetyDecision.message, safetyDecision.reason)
                                }
                                history.add("Step $step paused for ${safetyDecision.reason}")
                                continue
                            }
                            is SafetyGateDecision.HandoverToUser -> {
                                val res = awaitUserPause(
                                    state = ExecutionState.HANDOVER_USER,
                                    reason = AgentPauseReason.CAPTCHA_HANDOVER,
                                    title = "Manual Action Required",
                                    message = safetyDecision.message,
                                    primaryLabel = "Continue",
                                    step = step,
                                    mode = mode,
                                    onUpdate = onUpdate
                                )
                                if (res == PauseResolution.CANCEL) {
                                    return AgentRunResult(ExecutionState.CANCELLED, safetyDecision.message, AgentPauseReason.CAPTCHA_HANDOVER)
                                }
                                if (res == PauseResolution.SKIP_CELL) {
                                    return AgentRunResult(ExecutionState.PARTIAL, "Skipped app during handover.", AgentPauseReason.CAPTCHA_HANDOVER)
                                }
                                history.add("Step $step completed manual handover (${safetyDecision.reasonType})")
                                continue
                            }
                            is SafetyGateDecision.RequireUserConfirmation -> {
                                val res = awaitUserPause(
                                    state = ExecutionState.WAITING_APPROVAL,
                                    reason = AgentPauseReason.HIGH_RISK_CONFIRM,
                                    title = "Approval Required",
                                    message = "${safetyDecision.reason}\nAction: ${decision.reason}",
                                    primaryLabel = "Approve",
                                    step = step,
                                    mode = mode,
                                    onUpdate = onUpdate
                                )
                                if (res == PauseResolution.CANCEL) {
                                    return AgentRunResult(ExecutionState.CANCELLED, "Action cancelled by user.", AgentPauseReason.HIGH_RISK_CONFIRM)
                                }
                                userConfirmedAction = true
                            }
                            SafetyGateDecision.Allow -> Unit
                        }

                        // Mode-specific handling: Guide & Dry-Run never auto-tap!
                        if (mode == AgentOperationMode.GUIDE || mode == AgentOperationMode.DRY_RUN) {
                            val hint = buildGuideHint(action, decision.targetElement, obs, decision.reason, mode == AgentOperationMode.DRY_RUN)
                            hint?.let { overlayController.showGuideHint(it) }
                            val res = awaitUserPause(
                                state = ExecutionState.WAITING_APPROVAL,
                                reason = AgentPauseReason.NONE,
                                title = if (mode == AgentOperationMode.GUIDE) "Guide Mode" else "Dry-Run Preview",
                                message = decision.reason,
                                primaryLabel = if (mode == AgentOperationMode.GUIDE) "Done, Next" else "Execute Step",
                                step = step,
                                mode = mode,
                                guideHint = hint,
                                onUpdate = onUpdate
                            )
                            overlayController.clearActionPromptAndGuide()
                            if (res == PauseResolution.CANCEL) {
                                return AgentRunResult(ExecutionState.CANCELLED, "Stopped by user.")
                            }
                            if (mode == AgentOperationMode.GUIDE) {
                                history.add("Step $step guided: ${decision.reason}")
                                continue
                            }
                            userConfirmedAction = true
                        }

                        // Re-evaluate ActionSafetyGate via GuardedActionDispatcher right before final dispatch
                        val livePkg = liveForegroundPackageProvider() ?: obs.packageName
                        onUpdate(
                            AgentStepUpdate(
                                state = ExecutionState.RUNNING,
                                stepIndex = step,
                                maxSteps = maxSteps,
                                statusText = "Step $step/$maxSteps: ${decision.reason}",
                                logLine = "Step $step executing: ${decision.reason}"
                            )
                        )
                        overlayController.showFloatingPill("Step $step: ${decision.reason.take(28)}", mode, isPaused = false)

                        val dispatchOutcome = guardedDispatcher.dispatch(
                            controller = controller,
                            action = action,
                            targetElement = decision.targetElement,
                            context = SafetyContext(
                                foregroundPackage = livePkg,
                                observation = obs,
                                browserUrlCandidate = pruned.browserUrlCandidate,
                                operationMode = mode,
                                strictConfirmation = strictConfirmation,
                                allowPrePaymentReview = allowPrePaymentReview,
                                blockManualCoupons = blockManualCoupons,
                                userConfirmedThisAction = userConfirmedAction
                            )
                        )
                        val execResult = when (dispatchOutcome) {
                            is GuardedDispatchOutcome.Executed -> dispatchOutcome.result
                            is GuardedDispatchOutcome.Blocked -> {
                                when (val blocked = dispatchOutcome.decision) {
                                    is SafetyGateDecision.StopTask -> {
                                        val res = awaitUserPause(
                                            state = ExecutionState.HARD_PAUSED,
                                            reason = blocked.reason,
                                            title = if (blocked.reason == AgentPauseReason.PAYMENT_CONFIRM) "Payment Blocked" else "Protected Screen — Paused",
                                            message = blocked.message,
                                            primaryLabel = "Resume",
                                            step = step,
                                            mode = mode,
                                            onUpdate = onUpdate
                                        )
                                        if (res == PauseResolution.CANCEL) {
                                            return AgentRunResult(ExecutionState.CANCELLED, blocked.message, blocked.reason)
                                        }
                                        history.add("Step $step paused for ${blocked.reason}")
                                        continue
                                    }
                                    is SafetyGateDecision.HandoverToUser -> {
                                        val res = awaitUserPause(
                                            state = ExecutionState.HANDOVER_USER,
                                            reason = AgentPauseReason.CAPTCHA_HANDOVER,
                                            title = "Manual Action Required",
                                            message = blocked.message,
                                            primaryLabel = "Continue",
                                            step = step,
                                            mode = mode,
                                            onUpdate = onUpdate
                                        )
                                        if (res == PauseResolution.CANCEL) {
                                            return AgentRunResult(ExecutionState.CANCELLED, blocked.message, AgentPauseReason.CAPTCHA_HANDOVER)
                                        }
                                        history.add("Step $step handover (${blocked.reasonType})")
                                        continue
                                    }
                                    is SafetyGateDecision.DenyAction -> {
                                        history.add("Step $step blocked: ${blocked.reason}")
                                        continue
                                    }
                                    is SafetyGateDecision.RequireUserConfirmation -> {
                                        val res = awaitUserPause(
                                            state = ExecutionState.WAITING_APPROVAL,
                                            reason = AgentPauseReason.HIGH_RISK_CONFIRM,
                                            title = "Approval Required",
                                            message = "${blocked.reason}\nAction: ${decision.reason}",
                                            primaryLabel = "Approve",
                                            step = step,
                                            mode = mode,
                                            onUpdate = onUpdate
                                        )
                                        if (res == PauseResolution.CANCEL) {
                                            return AgentRunResult(ExecutionState.CANCELLED, "Action cancelled by user.", AgentPauseReason.HIGH_RISK_CONFIRM)
                                        }
                                        continue
                                    }
                                    SafetyGateDecision.Allow -> guardedDispatcher.blockedActionResult(blocked)
                                }
                            }
                        }
                        if (execResult.status != ExecutionState.COMPLETED) {
                            consecutiveNoChangeCount++
                            forceScreenshotNext = true
                            history.add("Step $step failed (${execResult.errorCode}): ${decision.reason}")
                            if (consecutiveNoChangeCount >= 3) {
                                val res = awaitUserPause(
                                    state = ExecutionState.HANDOVER_USER,
                                    reason = AgentPauseReason.NONE,
                                    title = "Agent Stuck",
                                    message = "Could not complete '${decision.reason}'. Adjust screen and tap Resume.",
                                    primaryLabel = "Resume",
                                    step = step,
                                    mode = mode,
                                    onUpdate = onUpdate
                                )
                                if (res == PauseResolution.CANCEL) {
                                    return AgentRunResult(ExecutionState.FAILED, "Could not complete '${decision.reason}'.")
                                }
                                consecutiveNoChangeCount = 0
                            }
                            continue
                        }

                        history.add("Step $step: ${decision.reason}")
                        delay(POST_ACTION_SETTLE_MS)
                        controller.waitForStableScreen(1500L)

                        val postObs = controller.observeScreen()
                        val postHash = postObs.computeFingerprint()
                        val baselineHash = pruned.stateHash
                        if ((postHash == baselineHash || (lastStateHash != null && postHash == lastStateHash)) &&
                            isScreenMutatingAction(action)
                        ) {
                            consecutiveNoChangeCount++
                            if (consecutiveNoChangeCount >= 2) {
                                forceScreenshotNext = true
                            }
                        } else {
                            consecutiveNoChangeCount = 0
                        }
                        lastStateHash = postHash
                    }
                }
            }

            return AgentRunResult(
                finalState = ExecutionState.PARTIAL,
                summary = "Reached maximum $maxSteps steps. Pause or give a follow-up instruction to continue."
            )
        } catch (e: CancellationException) {
            throw e
        } finally {
            activePauseDeferred?.cancel()
            activePauseDeferred = null
            if (hideOverlayOnExit) {
                overlayController.hideAll()
            }
        }
    }

    private suspend fun awaitUserPause(
        state: ExecutionState,
        reason: AgentPauseReason,
        title: String,
        message: String,
        primaryLabel: String,
        secondaryLabel: String = "Stop",
        step: Int,
        mode: AgentOperationMode,
        guideHint: GuideOverlayHint? = null,
        onUpdate: (AgentStepUpdate) -> Unit
    ): PauseResolution {
        val deferred = CompletableDeferred<PauseResolution>()
        activePauseDeferred = deferred
        onUpdate(
            AgentStepUpdate(
                state = state,
                stepIndex = step,
                maxSteps = maxSteps,
                statusText = title,
                pauseReason = reason,
                pendingMessage = message,
                guideHint = guideHint,
                logLine = "Paused [$reason]: $message"
            )
        )
        overlayController.showFloatingPill(title, mode, isPaused = true)
        overlayController.showActionPrompt(
            title = title,
            message = message,
            primaryLabel = primaryLabel,
            secondaryLabel = secondaryLabel,
            onPrimary = { deferred.complete(PauseResolution.RESUME) },
            onSecondary = {
                if (secondaryLabel == "Stop") {
                    deferred.complete(PauseResolution.CANCEL)
                } else {
                    deferred.complete(PauseResolution.SECONDARY_OPTION)
                }
            }
        )
        return try {
            deferred.await()
        } finally {
            if (activePauseDeferred === deferred) activePauseDeferred = null
            overlayController.clearActionPromptAndGuide()
        }
    }

    private fun buildGuideHint(
        action: UIAction,
        elem: UiElement?,
        obs: ScreenObservation,
        label: String,
        isDryRun: Boolean
    ): GuideOverlayHint? {
        if (elem != null && !elem.bounds.isEmpty) {
            return GuideOverlayHint(
                left = elem.bounds.left,
                top = elem.bounds.top,
                right = elem.bounds.right,
                bottom = elem.bounds.bottom,
                label = label,
                isDryRun = isDryRun
            )
        }
        if (action is UIAction.TapNormalized && obs.screenWidth > 0 && obs.screenHeight > 0) {
            val cx = ((action.xNorm / 1000f) * obs.screenWidth).toInt()
            val cy = ((action.yNorm / 1000f) * obs.screenHeight).toInt()
            val r = 48
            return GuideOverlayHint(
                left = (cx - r).coerceAtLeast(0),
                top = (cy - r).coerceAtLeast(0),
                right = (cx + r).coerceAtMost(obs.screenWidth),
                bottom = (cy + r).coerceAtMost(obs.screenHeight),
                label = label,
                isDryRun = isDryRun
            )
        }
        return null
    }

    private fun isScreenMutatingAction(action: UIAction): Boolean = when (action) {
        is UIAction.Tap,
        is UIAction.TapNormalized,
        is UIAction.Scroll,
        is UIAction.LaunchTarget,
        is UIAction.PressBack -> true
        else -> false
    }

    companion object {
        const val DEFAULT_MAX_STEPS = 20
        private const val MIN_INTERACTIVE_FOR_TREE_ONLY = 3
        private const val POST_ACTION_SETTLE_MS = 450L
    }
}
