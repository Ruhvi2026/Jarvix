package com.example.jarvix.di

import android.content.Context
import com.example.jarvix.accessibility.JarvixAccessibilityService
import com.example.jarvix.device.adapter.AccessibilityDeviceAdapter
import com.example.jarvix.device.adapter.MobileRunBridgeAdapter
import com.example.jarvix.device.adapter.ShizukuDeviceAdapter
import com.example.jarvix.device.controller.ExecutionRouter
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.edition.EditionCapabilities
import com.example.jarvix.domain.overlay.OverlayController
import com.example.jarvix.overlay.PowerOverlayController
import java.util.concurrent.ConcurrentHashMap

private class PowerEditionCapabilities(context: Context) : EditionCapabilities {
    private val accessibilityAdapter = AccessibilityDeviceAdapter()
    private val shizukuAdapter = ShizukuDeviceAdapter()
    private val mobileRunAdapter = MobileRunBridgeAdapter()
    private val router = ExecutionRouter(
        accessibilityAdapter = accessibilityAdapter,
        shizukuAdapter = shizukuAdapter,
        mobileRunBridgeAdapter = mobileRunAdapter
    )
    private val overlay = PowerOverlayController(context)
    private val callbackMap = ConcurrentHashMap<Pair<(Int, Int) -> Unit, (Boolean) -> Unit>, Pair<(Int, Int) -> Unit, (Boolean) -> Unit>>()

    override val isPowerEdition: Boolean = true
    override val supportsPhoneAutomation: Boolean = true
    override val supportsAccessibility: Boolean = true
    override val supportsShizuku: Boolean = true
    override val supportsRemoteBridge: Boolean = true
    override val supportsFineLocation: Boolean = true

    override fun activeDeviceControllerOrNull(): DeviceController = router

    override fun overlayController(): OverlayController = overlay

    override fun liveForegroundPackageProvider(): () -> String? = {
        JarvixAccessibilityService.foregroundPackageFlow.value
    }

    override fun isAccessibilityConnected(): Boolean = accessibilityAdapter.isServiceConnected()

    override fun isShizukuInstalledAndRunning(): Boolean = shizukuAdapter.isShizukuInstalledAndRunning()

    override fun isShizukuGranted(): Boolean = shizukuAdapter.isShizukuAvailable()

    override fun requestShizukuPermission(requestCode: Int) {
        shizukuAdapter.requestShizukuPermission(requestCode)
    }

    override fun addShizukuCallbacks(onPermission: (Int, Int) -> Unit, onBinderState: (Boolean) -> Unit) {
        callbackMap[onPermission to onBinderState] = onPermission to onBinderState
        shizukuAdapter.addPermissionCallback(onPermission)
        shizukuAdapter.addBinderStateCallback(onBinderState)
    }

    override fun removeShizukuCallbacks(onPermission: (Int, Int) -> Unit, onBinderState: (Boolean) -> Unit) {
        callbackMap.remove(onPermission to onBinderState)
        shizukuAdapter.removePermissionCallback(onPermission)
        shizukuAdapter.removeBinderStateCallback(onBinderState)
    }

    override fun updateMobileRunConfig(url: String, apiKey: String) {
        mobileRunAdapter.endpointUrl = url
        mobileRunAdapter.apiKey = apiKey
    }

    override fun release() {
        overlay.hideAll()
        shizukuAdapter.unregisterLifecycleListeners()
    }
}

object EditionExecutionFactory {
    fun createEditionCapabilities(context: Context): EditionCapabilities {
        return PowerEditionCapabilities(context)
    }
}
