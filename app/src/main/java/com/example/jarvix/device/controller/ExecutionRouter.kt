package com.example.jarvix.device.controller

import android.os.Build
import com.example.jarvix.device.adapter.AccessibilityDeviceAdapter
import com.example.jarvix.device.adapter.MobileRunBridgeAdapter
import com.example.jarvix.device.adapter.ShizukuDeviceAdapter
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenCaptureOutcome
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.CancellationException

/**
 * ExecutionRouter routes device execution across available controller adapters
 * in strict priority order:
 * 1. Official APIs (if configured)
 * 2. Accessibility Service (native AccessibilityDeviceAdapter)
 * 3. Shizuku (ShizukuDeviceAdapter)
 * 4. MobileRunBridge (MobileRunBridgeAdapter)
 */
class ExecutionRouter(
    val officialApiAdapter: DeviceController? = null,
    val accessibilityAdapter: DeviceController? = null,
    val shizukuAdapter: DeviceController? = null,
    val mobileRunBridgeAdapter: DeviceController? = null
) : com.example.jarvix.domain.ExecutionRouter {

    constructor(
        accessibilityAdapter: DeviceController?,
        shizukuAdapter: DeviceController?,
        remoteAdapter: DeviceController? = null
    ) : this(
        officialApiAdapter = null,
        accessibilityAdapter = accessibilityAdapter,
        shizukuAdapter = shizukuAdapter,
        mobileRunBridgeAdapter = remoteAdapter
    )

    val nativeAccessibilityAdapter: DeviceController? get() = accessibilityAdapter
    val remoteAdapter: DeviceController? get() = mobileRunBridgeAdapter

    private fun getOrderedAdapters(): List<DeviceController> {
        return listOfNotNull(
            officialApiAdapter,
            accessibilityAdapter,
            shizukuAdapter,
            mobileRunBridgeAdapter
        )
    }

    override fun getActiveAdapter(): DeviceController? {
        return getOrderedAdapters().firstOrNull { isAdapterAvailable(it) }
    }

    private fun isAdapterAvailable(adapter: DeviceController): Boolean {
        return when (adapter) {
            is AccessibilityDeviceAdapter -> adapter.isServiceConnected()
            is ShizukuDeviceAdapter -> adapter.isShizukuAvailable()
            is MobileRunBridgeAdapter -> adapter.isConfigured()
            else -> true
        }
    }

    override suspend fun getDeviceInfo(): DeviceInfo {
        for (adapter in getOrderedAdapters()) {
            if (isAdapterAvailable(adapter)) {
                try {
                    return adapter.getDeviceInfo()
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                }
            }
        }
        return DeviceInfo(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            osVersion = Build.VERSION.SDK_INT
        )
    }

    override suspend fun observeScreen(): ScreenObservation {
        for (adapter in getOrderedAdapters()) {
            if (isAdapterAvailable(adapter)) {
                try {
                    val obs = adapter.observeScreen()
                    if (obs.elements.isNotEmpty()) {
                        return obs
                    }
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                }
            }
        }
        return ScreenObservation(
            elements = emptyList(),
            screenWidth = 0,
            screenHeight = 0,
            density = 0f,
            rotation = 0,
            errorCode = ErrorCode.OBSERVATION_UNAVAILABLE
        )
    }

    override suspend fun launchTarget(packageName: String): ActionResult {
        return executeWithFallback { launchTarget(packageName) }
    }

    override suspend fun openWebUrl(url: String): ActionResult {
        return executeWithFallback { openWebUrl(url) }
    }

    override suspend fun tap(target: UiTarget): ActionResult {
        return executeWithFallback { tap(target) }
    }

    override suspend fun tapNormalized(xNorm: Int, yNorm: Int): ActionResult {
        return executeWithFallback { tapNormalized(xNorm, yNorm) }
    }

    override suspend fun longPress(target: UiTarget): ActionResult {
        return executeWithFallback { longPress(target) }
    }

    override suspend fun inputText(text: String, target: UiTarget): ActionResult {
        return inputText(text, target, submit = false)
    }

    override suspend fun inputText(text: String, target: UiTarget, submit: Boolean): ActionResult {
        return executeWithFallback { inputText(text, target, submit) }
    }

    override suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): ActionResult {
        return executeWithFallback { swipe(startX, startY, endX, endY, durationMs) }
    }

    override suspend fun scroll(forward: Boolean): ActionResult {
        return executeWithFallback { scroll(forward) }
    }

    override suspend fun pressBack(): ActionResult {
        return executeWithFallback { pressBack() }
    }

    override suspend fun takeScreenshot(): ActionResult {
        return executeWithFallback { takeScreenshot() }
    }

    override suspend fun captureScreenImage(): ScreenCaptureOutcome {
        var lastBlocked: ScreenCaptureOutcome.Blocked? = null
        for (adapter in getOrderedAdapters()) {
            if (!isAdapterAvailable(adapter)) continue
            try {
                val outcome = adapter.captureScreenImage()
                if (outcome is ScreenCaptureOutcome.Success) return outcome
                if (outcome is ScreenCaptureOutcome.Blocked) {
                    lastBlocked = outcome
                    if (outcome.errorCode == ErrorCode.FLAG_SECURE_BLOCKED) return outcome
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
            }
        }
        return lastBlocked ?: ScreenCaptureOutcome.Blocked(
            ErrorCode.CAPABILITY_UNAVAILABLE,
            "No screen capture adapter available"
        )
    }

    override suspend fun performSystemGlobal(action: String): ActionResult {
        return executeWithFallback { performSystemGlobal(action) }
    }

    override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean {
        for (adapter in getOrderedAdapters()) {
            if (isAdapterAvailable(adapter)) {
                try {
                    if (adapter.waitForStableScreen(timeoutMillis)) return true
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                }
            }
        }
        return false
    }

    override suspend fun routeAction(action: UIAction): ActionResult = executeAction(action)

    private suspend inline fun executeWithFallback(actionBlock: DeviceController.() -> ActionResult): ActionResult {
        var lastResult: ActionResult? = null
        for (adapter in getOrderedAdapters()) {
            if (!isAdapterAvailable(adapter)) continue
            try {
                val result = adapter.actionBlock()
                if (result.status == ExecutionState.COMPLETED) {
                    return result
                }
                lastResult = result
                // Never blindly replay a potentially executed action on a different adapter
                if (result.errorCode != ErrorCode.CAPABILITY_UNAVAILABLE &&
                    result.errorCode != ErrorCode.PERMISSION_NOT_GRANTED
                ) {
                    return result
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
            }
        }
        return lastResult ?: ActionResult(
            status = ExecutionState.FAILED,
            errorCode = ErrorCode.CAPABILITY_UNAVAILABLE
        )
    }
}
