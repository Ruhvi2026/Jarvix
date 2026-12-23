package com.example.jarvix.domain.autonomy

import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe default implementation of [ToolRegistry].
 */
class DefaultToolRegistry : ToolRegistry {
    private val tools = ConcurrentHashMap<String, Tool>()

    override fun registerTool(tool: Tool) {
        tools[tool.name] = tool
    }

    override fun unregisterTool(name: String): Boolean {
        return tools.remove(name) != null
    }

    override fun getRegisteredTools(): List<Tool> {
        return tools.values.toList()
    }

    override fun getToolByName(name: String): Tool? {
        return tools[name]
    }
}
