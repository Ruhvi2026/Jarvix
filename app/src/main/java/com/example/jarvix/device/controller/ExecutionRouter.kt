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
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiTarget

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
        for (adapter in getOrderedAdapters()) {
            if (isAdapterAvailable(adapter)) {
                return adapter
            }
        }
        return getOrderedAdapters().firstOrNull()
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
                } catch (_: Throwable) {}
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
                    if (obs.elements.isNotEmpty() || obs.screenWidth > 0) {
                        return obs
                    }
                } catch (_: Throwable) {}
            }
        }
        return ScreenObservation(emptyList(), 0, 0, 0f, 0)
    }

    override suspend fun launchTarget(packageName: String): ActionResult {
        return executeWithFallback { launchTarget(packageName) }
    }

    override suspend fun tap(target: UiTarget): ActionResult {
        return executeWithFallback { tap(target) }
    }

    override suspend fun longPress(target: UiTarget): ActionResult {
        return executeWithFallback { longPress(target) }
    }

    override suspend fun inputText(text: String, target: UiTarget): ActionResult {
        return executeWithFallback { inputText(text, target) }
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

    override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean {
        for (adapter in getOrderedAdapters()) {
            if (isAdapterAvailable(adapter)) {
                try {
                    if (adapter.waitForStableScreen(timeoutMillis)) {
                        return true
                    }
                } catch (_: Throwable) {}
            }
        }
        return false
    }

    override suspend fun routeAction(action: UIAction): ActionResult {
        return executeAction(action)
    }

    private inline fun executeWithFallback(actionBlock: DeviceController.() -> ActionResult): ActionResult {
        var lastResult: ActionResult? = null
        for (adapter in getOrderedAdapters()) {
            if (isAdapterAvailable(adapter)) {
                try {
                    val result = adapter.actionBlock()
                    if (result.status == ExecutionState.COMPLETED) {
                        return result
                    }
                    lastResult = result
                } catch (_: Throwable) {}
            }
        }
        return lastResult ?: ActionResult(
            status = ExecutionState.FAILED,
            errorCode = ErrorCode.EXECUTION_FAILED
        )
    }
}
