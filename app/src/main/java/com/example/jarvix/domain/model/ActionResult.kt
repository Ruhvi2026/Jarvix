package com.example.jarvix.domain.model

enum class ErrorCode {
    NONE,
    TARGET_NOT_FOUND,
    PERMISSION_NOT_GRANTED,
    CAPABILITY_UNAVAILABLE,
    EXECUTION_FAILED,
    SCREEN_CHANGED,
    VERIFICATION_FAILED,
    OBSERVATION_UNAVAILABLE,
    BLOCKED_BY_GUARDRAIL,
    FLAG_SECURE_BLOCKED,
    NETWORK_UNAVAILABLE
}

data class VerificationResult(
    val verified: Boolean,
    val reason: String? = null
)

data class ActionResult(
    val status: ExecutionState,
    val errorCode: ErrorCode = ErrorCode.NONE,
    val retryable: Boolean = false,
    val evidenceRefs: List<String> = emptyList(),
    val traceId: String = ""
) {
    companion object {
        fun Error(errorCode: ErrorCode): ActionResult = ActionResult(
            status = ExecutionState.FAILED,
            errorCode = errorCode
        )
    }
}

enum class ExecutionState {
    CREATED,
    UNDERSTANDING,
    PLANNING,
    WAITING_APPROVAL,
    HARD_PAUSED,
    HANDOVER_USER,
    RUNNING,
    VERIFYING,
    RECOVERING,
    COMPLETED,
    PARTIAL,
    FAILED,
    CANCELLED,
    ERROR
}
