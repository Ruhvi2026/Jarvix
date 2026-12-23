package com.example.jarvix.domain.autonomy

/**
 * Data model representing a tool available for execution within JarviX.
 *
 * @param name Unique name identifier of the tool.
 * @param description Human-readable description of what the tool does.
 * @param parameters Parameter definitions or default arguments required by the tool.
 * @param riskLevel The potential impact or danger of executing this tool.
 */
data class Tool(
    val name: String,
    val description: String,
    val parameters: Map<String, String> = emptyMap(),
    val riskLevel: RiskLevel = RiskLevel.LOW
)
