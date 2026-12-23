package com.example.jarvix.domain.autonomy

/**
 * Defines the operating mode for AI autonomy and safety guardrails.
 */
enum class AutonomyMode {
    /**
     * Safe mode requiring explicit user confirmation for medium, high, and critical risk operations.
     */
    CONTROLLED,

    /**
     * Advanced mode allowing automated execution of low, medium, and high risk actions,
     * while retaining user approval for critical risk operations.
     */
    ADVANCED_AUTONOMOUS
}
