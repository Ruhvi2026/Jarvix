package com.example.jarvix.domain.edition

import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.overlay.NoOpOverlayController
import com.example.jarvix.domain.overlay.OverlayController

/**
 * Flavor-neutral capability contract separating Standard (Play-safe) from Power (Full Phone Agent).
 * Shared UI and orchestration code should depend on this contract rather than concrete adapters.
 */
interface EditionCapabilities {
    val isPowerEdition: Boolean
    val supportsPhoneAutomation: Boolean
    val supportsAccessibility: Boolean
    val supportsShizuku: Boolean
    val supportsRemoteBridge: Boolean
    val supportsFineLocation: Boolean

    fun activeDeviceControllerOrNull(): DeviceController?
    fun overlayController(): OverlayController
    fun liveForegroundPackageProvider(): () -> String? = { null }
    fun isAccessibilityConnected(): Boolean = false
    fun isShizukuInstalledAndRunning(): Boolean = false
    fun isShizukuGranted(): Boolean = false
    fun requestShizukuPermission(requestCode: Int = 1001) = Unit
    fun addShizukuCallbacks(onPermission: (Int, Int) -> Unit, onBinderState: (Boolean) -> Unit) = Unit
    fun removeShizukuCallbacks(onPermission: (Int, Int) -> Unit, onBinderState: (Boolean) -> Unit) = Unit
    fun updateMobileRunConfig(url: String, apiKey: String) = Unit
    fun release() = Unit
}

object NoOpEditionCapabilities : EditionCapabilities {
    override val isPowerEdition: Boolean = false
    override val supportsPhoneAutomation: Boolean = false
    override val supportsAccessibility: Boolean = false
    override val supportsShizuku: Boolean = false
    override val supportsRemoteBridge: Boolean = false
    override val supportsFineLocation: Boolean = false
    override fun activeDeviceControllerOrNull(): DeviceController? = null
    override fun overlayController(): OverlayController = NoOpOverlayController
}
