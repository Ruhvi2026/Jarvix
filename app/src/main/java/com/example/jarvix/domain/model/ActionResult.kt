package com.example.jarvix.domain.model

enum class ErrorCode {
    NONE,
    TARGET_NOT_FOUND,
    PERMISSION_NOT_GRANTED,
    CAPABILITY_UNAVAILABLE,
    EXECUTION_FAILED,
    SCREEN_CHANGED,
    VERIFICATION_FAILED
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
)

enum class ExecutionState {
    CREATED,
    UNDERSTANDING,
    PLANNING,
    WAITING_APPROVAL,
    RUNNING,
    VERIFYING,
    RECOVERING,
    COMPLETED,
    PARTIAL,
    FAILED,
    CANCELLED,
    ERROR
}
