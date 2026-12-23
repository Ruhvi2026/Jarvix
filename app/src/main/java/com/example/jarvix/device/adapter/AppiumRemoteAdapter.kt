package com.example.jarvix.device.adapter

import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiTarget

/**
 * @deprecated Appium remote adapter is deprecated in favor of native accessibility, Shizuku, and HTTP MobileRun bridges.
 * Standard Appium server execution requires an external PC/Appium server host and is not supported natively inside the standalone phone process.
 * Native standalone phone-control paths execute via AccessibilityDeviceAdapter or ShizukuDeviceAdapter.
 */
@Deprecated(
    message = "AppiumRemoteAdapter is deprecated; standalone phone control uses AccessibilityDeviceAdapter or ShizukuDeviceAdapter.",
    level = DeprecationLevel.WARNING
)
class AppiumRemoteAdapter(
    var serverUrl: String = ""
) : DeviceController {

    fun isAvailable(): Boolean = false

    override suspend fun getDeviceInfo(): DeviceInfo {
        return DeviceInfo(
            manufacturer = "Appium",
            model = "Remote Server (Deprecated)",
            osVersion = 0
        )
    }

    override suspend fun observeScreen(): ScreenObservation {
        return ScreenObservation(
            elements = emptyList(),
            screenWidth = 0,
            screenHeight = 0,
            density = 0f,
            rotation = 0,
            errorCode = ErrorCode.CAPABILITY_UNAVAILABLE
        )
    }

    override suspend fun launchTarget(packageName: String): ActionResult {
        return ActionResult.Error(ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun tap(target: UiTarget): ActionResult {
        return ActionResult.Error(ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun longPress(target: UiTarget): ActionResult {
        return ActionResult.Error(ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun inputText(text: String, target: UiTarget): ActionResult {
        return ActionResult.Error(ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): ActionResult {
        return ActionResult.Error(ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun scroll(forward: Boolean): ActionResult {
        return ActionResult.Error(ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun pressBack(): ActionResult {
        return ActionResult.Error(ErrorCode.CAPABILITY_UNAVAILABLE)
    }

    override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean {
        return false
    }
}
