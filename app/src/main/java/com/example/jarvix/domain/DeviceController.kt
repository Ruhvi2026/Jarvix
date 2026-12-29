package com.example.jarvix.domain

import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenCaptureOutcome
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiTarget

/**
 * Domain interface defining hardware and OS automation contracts for Jarvis.
 */
interface DeviceController {
    fun isAdapterAvailable(): Boolean = true

    suspend fun getDeviceInfo(): DeviceInfo
    suspend fun observeScreen(): ScreenObservation

    suspend fun executeAction(action: UIAction): ActionResult = when (action) {
        is UIAction.Tap -> tap(action.target)
        is UIAction.TapNormalized -> tapNormalized(action.xNorm, action.yNorm)
        is UIAction.LongPress -> longPress(action.target)
        is UIAction.InputText -> inputText(action.text, action.target, action.submit)
        is UIAction.Swipe -> swipe(action.startX, action.startY, action.endX, action.endY, action.durationMs)
        is UIAction.Scroll -> scroll(action.forward)
        is UIAction.PressBack -> pressBack()
        is UIAction.LaunchTarget -> launchTarget(action.packageName)
        is UIAction.OpenWebUrl -> openWebUrl(action.url)
        is UIAction.TakeScreenshot -> takeScreenshot()
        is UIAction.SystemGlobal -> performSystemGlobal(action.action)
        else -> ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    suspend fun launchTarget(packageName: String): ActionResult
    suspend fun openWebUrl(url: String): ActionResult =
        ActionResult(status = ExecutionState.FAILED, errorCode = ErrorCode.CAPABILITY_UNAVAILABLE)
    suspend fun tap(target: UiTarget): ActionResult
    suspend fun tapNormalized(xNorm: Int, yNorm: Int): ActionResult =
        ActionResult(status = ExecutionState.FAILED, errorCode = ErrorCode.CAPABILITY_UNAVAILABLE)
    suspend fun longPress(target: UiTarget): ActionResult
    suspend fun inputText(text: String, target: UiTarget): ActionResult
    suspend fun inputText(text: String, target: UiTarget, submit: Boolean): ActionResult = inputText(text, target)
    suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 300L
    ): ActionResult = ActionResult(status = ExecutionState.FAILED, errorCode = ErrorCode.CAPABILITY_UNAVAILABLE)

    suspend fun scroll(forward: Boolean): ActionResult
    suspend fun pressBack(): ActionResult
    suspend fun takeScreenshot(): ActionResult =
        ActionResult(status = ExecutionState.FAILED, errorCode = ErrorCode.CAPABILITY_UNAVAILABLE)

    suspend fun captureScreenImage(): ScreenCaptureOutcome =
        ScreenCaptureOutcome.Blocked(ErrorCode.CAPABILITY_UNAVAILABLE, "In-memory screen capture unavailable")

    suspend fun performSystemGlobal(action: String): ActionResult =
        ActionResult(status = ExecutionState.FAILED, errorCode = ErrorCode.CAPABILITY_UNAVAILABLE)

    suspend fun waitForStableScreen(timeoutMillis: Long = 5000L): Boolean
}
