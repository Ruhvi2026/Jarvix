package com.example.jarvix.data.remote

sealed class JarvisApiError(val code: String, override val message: String) : Exception(message) {
    class Unauthorized(message: String = "Please sign in to Jarvis.") : JarvisApiError("UNAUTHORIZED", message)
    class QuotaExceeded(message: String = "Daily usage limit reached.") : JarvisApiError("QUOTA_EXCEEDED", message)
    class GlobalBudgetExhausted(message: String = "Service quota temporarily exhausted.") : JarvisApiError("GLOBAL_BUDGET_EXHAUSTED", message)
    class AiDisabled(message: String = "Jarvis AI service is temporarily paused.") : JarvisApiError("AI_DISABLED", message)
    class NetworkUnavailable(message: String = "Network unavailable. Please check your connection.") : JarvisApiError("NETWORK_UNAVAILABLE", message)
    class ServerError(code: String, message: String) : JarvisApiError(code, message)
}

data class JarvisAccountInfo(
    val userId: String,
    val email: String?,
    val plan: String,
    val edition: String,
    val powerAgentEnabled: Boolean
)

data class JarvisUsageInfo(
    val plan: String,
    val dailyRequestLimit: Int,
    val resetAtIso: String
)
