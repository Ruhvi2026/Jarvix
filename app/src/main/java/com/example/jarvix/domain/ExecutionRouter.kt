package com.example.jarvix.domain

import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.UIAction

/**
 * Domain interface for routing device control execution across multiple available adapters
 * (Accessibility, Shizuku, Remote Companion) with fallback policy and route prioritization.
 */
interface ExecutionRouter : DeviceController {
    /**
     * Returns the currently active primary adapter based on priority and availability.
     */
    fun getActiveAdapter(): DeviceController?

    /**
     * Routes a [UIAction] through available adapters according to priority and fallback rules.
     */
    suspend fun routeAction(action: UIAction): ActionResult = executeAction(action)
}
