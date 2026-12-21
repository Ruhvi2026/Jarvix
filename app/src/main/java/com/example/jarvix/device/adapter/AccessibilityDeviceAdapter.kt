package com.example.jarvix.device.adapter

import com.example.jarvix.accessibility.JarvixAccessibilityService
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiTarget

class AccessibilityDeviceAdapter : DeviceController {

    private fun getService(): JarvixAccessibilityService? {
        return JarvixAccessibilityService.instance
    }

    fun isServiceConnected(): Boolean {
        return getService() != null
    }

    override suspend fun getDeviceInfo(): DeviceInfo {
        return getService()?.getDeviceInfo() ?: throw IllegalStateException("Accessibility service not connected")
    }

    override suspend fun observeScreen(): ScreenObservation {
        return getService()?.observeScreen() ?: throw IllegalStateException("Accessibility service not connected")
    }

    override suspend fun launchTarget(packageName: String): ActionResult {
        return getService()?.launchTarget(packageName) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun tap(target: UiTarget): ActionResult {
        return getService()?.tap(target) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun longPress(target: UiTarget): ActionResult {
        return getService()?.longPress(target) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun inputText(text: String, target: UiTarget): ActionResult {
        return getService()?.inputText(text, target) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): ActionResult {
        return getService()?.swipe(startX, startY, endX, endY, durationMs) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun scroll(forward: Boolean): ActionResult {
        return getService()?.scroll(forward) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun pressBack(): ActionResult {
        return getService()?.pressBack() ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean {
        return getService()?.waitForStableScreen(timeoutMillis) ?: false
    }
}
