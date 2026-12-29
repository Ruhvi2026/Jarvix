package com.example.jarvix.domain.autonomy

/**
 * Domain contract governing safety confirmation requirements and hard-block rules for tools.
 */
interface AutonomyPolicy {
    /**
     * Determines whether user confirmation/approval is required prior to executing the given tool.
     */
    fun shouldRequireUserApproval(tool: Tool): Boolean

    /**
     * Evaluates whether the given tool is permitted to execute under policy rules.
     */
    fun canExecuteTool(tool: Tool): Boolean
}
