package com.example.jarvix.domain.agent

enum class AgentOperationMode(val key: String, val label: String) {
    DRIVE("drive", "Drive"),
    GUIDE("guide", "Guide"),
    DRY_RUN("dry_run", "Dry-Run");

    companion object {
        fun fromKey(key: String?): AgentOperationMode {
            return entries.firstOrNull { it.key == key } ?: DRIVE
        }
    }
}

enum class AgentPauseReason {
    NONE,
    BANKING_BLOCKED,
    CAPTCHA_HANDOVER,
    PAYMENT_CONFIRM,
    HIGH_RISK_CONFIRM,
    NETWORK_LOST,
    FLAG_SECURE_BLOCKED,
    EXISTING_CART_DECISION,
    LOGIN_CHOICE,
    LOGIN_REQUIRED_BLOCKED
}

data class GuideOverlayHint(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val label: String,
    val isDryRun: Boolean = false
)
