package com.example.jarvix.domain.guardrails

import com.example.jarvix.domain.agent.AgentOperationMode
import com.example.jarvix.domain.agent.AgentPauseReason
import com.example.jarvix.domain.autonomy.RiskLevel
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiElement

sealed interface SafetyGateDecision {
    data object Allow : SafetyGateDecision
    data class DenyAction(val reason: String) : SafetyGateDecision
    data class RequireUserConfirmation(
        val reason: String,
        val riskLevel: RiskLevel
    ) : SafetyGateDecision
    data class HandoverToUser(
        val reasonType: String,
        val message: String
    ) : SafetyGateDecision
    data class StopTask(
        val reason: AgentPauseReason,
        val matchedTarget: String,
        val message: String
    ) : SafetyGateDecision
}

data class SafetyContext(
    val foregroundPackage: String? = null,
    val observation: ScreenObservation? = null,
    val browserUrlCandidate: String? = null,
    val operationMode: AgentOperationMode = AgentOperationMode.DRIVE,
    val strictConfirmation: Boolean = true,
    val allowPrePaymentReview: Boolean = false,
    val blockManualCoupons: Boolean = false,
    val userConfirmedThisAction: Boolean = false,
    val isSavedPreferredDirectCall: Boolean = false
)

/**
 * Single domain-level safety boundary shared across AIOrchestrator, PhoneUseAgentLoop,
 * ComparisonSubAgentRunner, screen-read/LLM-context paths, and device execution adapters.
 */
class ActionSafetyGate(
    val guardrailEngine: HardGuardrailEngine = HardGuardrailEngine()
) {

    fun isPackageBlocked(packageName: String?): Boolean = guardrailEngine.isPackageBlocked(packageName)

    fun evaluateScreenForReadOrCapture(
        observation: ScreenObservation?,
        browserUrlCandidate: String? = null,
        liveForegroundPackage: String? = null
    ): SafetyGateDecision {
        if (liveForegroundPackage != null && guardrailEngine.isPackageBlocked(liveForegroundPackage)) {
            return SafetyGateDecision.StopTask(
                reason = AgentPauseReason.BANKING_BLOCKED,
                matchedTarget = liveForegroundPackage,
                message = "Protected banking, UPI, or security app ($liveForegroundPackage) is in foreground. Task paused."
            )
        }
        if (observation == null) return SafetyGateDecision.Allow
        return mapVerdict(guardrailEngine.evaluateScreen(observation, browserUrlCandidate))
    }

    fun evaluateAction(
        action: UIAction,
        targetElement: UiElement? = null,
        context: SafetyContext = SafetyContext()
    ): SafetyGateDecision {
        // 1. Live foreground package hard check before any action
        val livePkg = context.foregroundPackage ?: context.observation?.packageName
        if (!livePkg.isNullOrBlank() && guardrailEngine.isPackageBlocked(livePkg)) {
            return SafetyGateDecision.StopTask(
                reason = AgentPauseReason.BANKING_BLOCKED,
                matchedTarget = livePkg,
                message = "Protected banking, UPI, or security app ($livePkg) detected. Action blocked."
            )
        }

        // 2. Check screen context if observation is present and action reads/interacts with screen
        if (context.observation != null && isScreenDependentAction(action)) {
            val screenVerdict = guardrailEngine.evaluateScreen(context.observation, context.browserUrlCandidate)
            if (screenVerdict !is GuardrailVerdict.Allow) {
                return mapVerdict(screenVerdict)
            }
        }

        // 3. Direct call exception ONLY for explicitly saved preferred contacts
        if (action is UIAction.PlaceCall && context.isSavedPreferredDirectCall) {
            return SafetyGateDecision.Allow
        }

        // 4. Evaluate action + resolved target + fail-closed TapNormalized handling
        val actionVerdict = guardrailEngine.evaluateAction(
            action = action,
            targetElement = targetElement,
            strictConfirmation = context.strictConfirmation,
            allowPrePaymentReview = context.allowPrePaymentReview,
            blockManualCoupons = context.blockManualCoupons,
            screenObservation = context.observation,
            browserUrlCandidate = context.browserUrlCandidate
        )

        val decision = mapVerdict(actionVerdict)
        if (decision is SafetyGateDecision.RequireUserConfirmation && context.userConfirmedThisAction) {
            return SafetyGateDecision.Allow
        }
        return decision
    }

    private fun mapVerdict(verdict: GuardrailVerdict): SafetyGateDecision = when (verdict) {
        GuardrailVerdict.Allow -> SafetyGateDecision.Allow
        is GuardrailVerdict.DenyStep -> SafetyGateDecision.DenyAction(verdict.reason)
        is GuardrailVerdict.HardPause -> SafetyGateDecision.StopTask(
            reason = verdict.reason,
            matchedTarget = verdict.matchedTarget,
            message = verdict.message
        )
        is GuardrailVerdict.HandoverUser -> SafetyGateDecision.HandoverToUser(
            reasonType = verdict.reasonType,
            message = verdict.message
        )
        is GuardrailVerdict.RequireConfirmation -> SafetyGateDecision.RequireUserConfirmation(
            reason = verdict.reason,
            riskLevel = verdict.riskLevel
        )
    }

    private fun isScreenDependentAction(action: UIAction): Boolean = when (action) {
        is UIAction.Tap,
        is UIAction.TapNormalized,
        is UIAction.LongPress,
        is UIAction.InputText,
        is UIAction.Swipe,
        is UIAction.Scroll,
        is UIAction.TakeScreenshot,
        is UIAction.ReadActiveScreen -> true
        else -> false
    }
}
