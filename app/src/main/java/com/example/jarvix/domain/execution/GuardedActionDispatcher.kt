package com.example.jarvix.domain.execution

import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.guardrails.ActionSafetyGate
import com.example.jarvix.domain.guardrails.SafetyContext
import com.example.jarvix.domain.guardrails.SafetyGateDecision
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiElement

sealed interface GuardedDispatchOutcome {
    data class Executed(val result: ActionResult) : GuardedDispatchOutcome
    data class Blocked(val decision: SafetyGateDecision) : GuardedDispatchOutcome
}

/**
 * Wraps any [DeviceController] dispatch behind [ActionSafetyGate] so no UI/OS action
 * can execute without passing the shared Kotlin safety policy first.
 */
class GuardedActionDispatcher(
    private val safetyGate: ActionSafetyGate
) {
    suspend fun dispatch(
        controller: DeviceController,
        action: UIAction,
        targetElement: UiElement? = null,
        context: SafetyContext = SafetyContext()
    ): GuardedDispatchOutcome {
        val decision = safetyGate.evaluateAction(action, targetElement, context)
        if (decision !is SafetyGateDecision.Allow) {
            return GuardedDispatchOutcome.Blocked(decision)
        }
        val result = controller.executeAction(action)
        return GuardedDispatchOutcome.Executed(result)
    }

    fun blockedActionResult(decision: SafetyGateDecision, traceId: String = ""): ActionResult {
        val code = when (decision) {
            is SafetyGateDecision.StopTask,
            is SafetyGateDecision.HandoverToUser,
            is SafetyGateDecision.DenyAction -> ErrorCode.PERMISSION_NOT_GRANTED
            is SafetyGateDecision.RequireUserConfirmation -> ErrorCode.PERMISSION_NOT_GRANTED
            SafetyGateDecision.Allow -> ErrorCode.NONE
        }
        val status = when (decision) {
            is SafetyGateDecision.StopTask -> ExecutionState.HARD_PAUSED
            is SafetyGateDecision.HandoverToUser -> ExecutionState.HANDOVER_USER
            is SafetyGateDecision.RequireUserConfirmation -> ExecutionState.WAITING_APPROVAL
            else -> ExecutionState.FAILED
        }
        return ActionResult(status = status, errorCode = code, traceId = traceId)
    }
}
