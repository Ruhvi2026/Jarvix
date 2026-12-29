package com.example.jarvix.device.adapter

import com.example.jarvix.accessibility.JarvixAccessibilityService
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenCaptureOutcome
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiTarget

class AccessibilityDeviceAdapter : DeviceController {

    private fun getService(): JarvixAccessibilityService? = JarvixAccessibilityService.instance

    fun isServiceConnected(): Boolean = getService() != null

    override fun isAdapterAvailable(): Boolean = isServiceConnected()

    override suspend fun getDeviceInfo(): DeviceInfo {
        return getService()?.getDeviceInfo() ?: throw IllegalStateException("Accessibility service not connected")
    }

    override suspend fun observeScreen(): ScreenObservation {
        return getService()?.observeScreen() ?: throw IllegalStateException("Accessibility service not connected")
    }

    override suspend fun launchTarget(packageName: String): ActionResult {
        return getService()?.launchTarget(packageName) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun openWebUrl(url: String): ActionResult {
        return getService()?.openWebUrl(url) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun tap(target: UiTarget): ActionResult {
        return getService()?.tap(target) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun tapNormalized(xNorm: Int, yNorm: Int): ActionResult {
        return getService()?.tapNormalized(xNorm, yNorm)
            ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun longPress(target: UiTarget): ActionResult {
        return getService()?.longPress(target) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun inputText(text: String, target: UiTarget): ActionResult {
        return inputText(text, target, submit = false)
    }

    override suspend fun inputText(text: String, target: UiTarget, submit: Boolean): ActionResult {
        return getService()?.inputText(text, target, submit)
            ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): ActionResult {
        return getService()?.swipe(startX, startY, endX, endY, durationMs)
            ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun scroll(forward: Boolean): ActionResult {
        return getService()?.scroll(forward) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun pressBack(): ActionResult {
        return getService()?.pressBack() ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun takeScreenshot(): ActionResult {
        return getService()?.takeScreenshotAction() ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun captureScreenImage(): ScreenCaptureOutcome {
        return getService()?.captureScreenImage()
            ?: ScreenCaptureOutcome.Blocked(ErrorCode.CAPABILITY_UNAVAILABLE, "Accessibility service not connected")
    }

    override suspend fun performSystemGlobal(action: String): ActionResult {
        return getService()?.performSystemGlobal(action) ?: ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean {
        return getService()?.waitForStableScreen(timeoutMillis) ?: false
    }
}
