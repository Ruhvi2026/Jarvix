package com.example.jarvix.domain.verification

import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.VerificationResult
import com.example.jarvix.domain.planner.PlanStep
import com.example.jarvix.domain.planner.Postcondition
import com.example.jarvix.domain.planner.Precondition

/**
 * Interface responsible for evaluating step preconditions and postconditions
 * against pre- and post-action screen observations.
 */
interface VerificationEngine {
    /**
     * Evaluates whether a plan step's precondition is satisfied before execution.
     */
    fun verifyPrecondition(step: PlanStep, screenObservation: ScreenObservation?): VerificationResult

    /**
     * Evaluates whether a plan step's postcondition is satisfied after execution.
     */
    fun verifyPostcondition(
        step: PlanStep,
        preObservation: ScreenObservation?,
        postObservation: ScreenObservation?,
        actionResult: ActionResult
    ): VerificationResult
}

/**
 * Default implementation of [VerificationEngine].
 */
class DefaultVerificationEngine : VerificationEngine {

    override fun verifyPrecondition(step: PlanStep, screenObservation: ScreenObservation?): VerificationResult {
        val precondition = step.precondition
        if (precondition is Precondition.None) {
            return VerificationResult(verified = true, reason = "No precondition required")
        }
        if (screenObservation != null && screenObservation.errorCode == ErrorCode.OBSERVATION_UNAVAILABLE) {
            return VerificationResult(
                verified = false,
                reason = "Precondition verification failed: Screen observation unavailable"
            )
        }
        val satisfied = precondition.evaluate(screenObservation)
        return if (satisfied) {
            VerificationResult(verified = true, reason = "Precondition satisfied: ${precondition.description}")
        } else {
            VerificationResult(verified = false, reason = "Precondition failed: ${precondition.description}")
        }
    }

    override fun verifyPostcondition(
        step: PlanStep,
        preObservation: ScreenObservation?,
        postObservation: ScreenObservation?,
        actionResult: ActionResult
    ): VerificationResult {
        val postcondition = step.postcondition
        if (postcondition is Postcondition.None) {
            return VerificationResult(verified = true, reason = "No postcondition required")
        }
        if (actionResult.errorCode == ErrorCode.OBSERVATION_UNAVAILABLE ||
            (postObservation != null && postObservation.errorCode == ErrorCode.OBSERVATION_UNAVAILABLE)
        ) {
            return VerificationResult(
                verified = false,
                reason = "Postcondition verification failed: Screen observation unavailable"
            )
        }
        return postcondition.evaluate(preObservation, postObservation, actionResult)
    }
}
