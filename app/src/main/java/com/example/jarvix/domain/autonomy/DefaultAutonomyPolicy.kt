package com.example.jarvix.domain.autonomy

/**
 * Default implementation of [AutonomyPolicy] enforcing mode-based risk thresholds.
 */
class DefaultAutonomyPolicy(
    initialMode: AutonomyMode = AutonomyMode.CONTROLLED
) : AutonomyPolicy {

    @Volatile
    private var currentMode: AutonomyMode = initialMode

    override fun getMode(): AutonomyMode = currentMode

    override fun setMode(mode: AutonomyMode) {
        currentMode = mode
    }

    override fun shouldRequireUserApproval(tool: Tool): Boolean {
        return when (currentMode) {
            AutonomyMode.CONTROLLED -> tool.riskLevel != RiskLevel.LOW
            AutonomyMode.ADVANCED_AUTONOMOUS -> tool.riskLevel == RiskLevel.CRITICAL
        }
    }

    override fun canExecuteTool(tool: Tool): Boolean {
        return true
    }
}
