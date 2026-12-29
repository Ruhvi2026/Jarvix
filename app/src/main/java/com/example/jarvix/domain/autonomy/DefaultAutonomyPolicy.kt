package com.example.jarvix.domain.autonomy

/**
 * Default implementation of [AutonomyPolicy].
 * External communication, irreversible, high, and critical actions always require user approval;
 * hard-blocked financial/security tools are never permitted.
 */
class DefaultAutonomyPolicy : AutonomyPolicy {

    override fun shouldRequireUserApproval(tool: Tool): Boolean {
        val lower = tool.name.lowercase()
        if (lower in ALWAYS_CONFIRM_TOOLS) return true
        return tool.riskLevel != RiskLevel.LOW
    }

    override fun canExecuteTool(tool: Tool): Boolean {
        return tool.name.lowercase() !in HARD_DENIED_TOOLS
    }

    companion object {
        private val ALWAYS_CONFIRM_TOOLS = setOf(
            "placecall",
            "sendsms",
            "sendwhatsappmessage",
            "send_sms",
            "send_whatsapp",
            "place_call"
        )
        private val HARD_DENIED_TOOLS = setOf(
            "payment",
            "upi_transfer",
            "transfer_money",
            "place_order"
        )
    }
}
