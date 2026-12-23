package com.example.jarvix.domain.autonomy

/**
 * Domain interface for registering, unregistering, and discovering available tools.
 */
interface ToolRegistry {
    /**
     * Registers a new tool or updates an existing tool definition.
     */
    fun registerTool(tool: Tool)

    /**
     * Unregisters a tool by name.
     * @return `true` if the tool was removed, `false` if it was not found.
     */
    fun unregisterTool(name: String): Boolean

    /**
     * Returns a list of all currently registered tools.
     */
    fun getRegisteredTools(): List<Tool>

    /**
     * Retrieves a registered tool by its name.
     * @return The [Tool] if registered, or `null` otherwise.
     */
    fun getToolByName(name: String): Tool?
}
