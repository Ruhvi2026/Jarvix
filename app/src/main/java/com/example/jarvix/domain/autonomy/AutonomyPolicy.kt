package com.example.jarvix.domain.autonomy

/**
 * Domain contract governing autonomy rules and safety confirmation requirements for tools.
 */
interface AutonomyPolicy {
    /**
     * Returns the current [AutonomyMode].
     */
    fun getMode(): AutonomyMode

    /**
     * Updates the current [AutonomyMode].
     */
    fun setMode(mode: AutonomyMode)

    /**
     * Determines whether user confirmation/approval is required prior to executing the given tool.
     */
    fun shouldRequireUserApproval(tool: Tool): Boolean

    /**
     * Evaluates whether the given tool is permitted to execute under current policy rules.
     */
    fun canExecuteTool(tool: Tool): Boolean
}
