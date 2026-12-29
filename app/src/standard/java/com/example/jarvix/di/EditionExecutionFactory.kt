package com.example.jarvix.di

import android.content.Context
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.edition.EditionCapabilities
import com.example.jarvix.domain.overlay.NoOpOverlayController
import com.example.jarvix.domain.overlay.OverlayController

private class StandardEditionCapabilities : EditionCapabilities {
    override val isPowerEdition: Boolean = false
    override val supportsPhoneAutomation: Boolean = false
    override val supportsAccessibility: Boolean = false
    override val supportsShizuku: Boolean = false
    override val supportsRemoteBridge: Boolean = false
    override val supportsFineLocation: Boolean = false

    override fun activeDeviceControllerOrNull(): DeviceController? = null
    override fun overlayController(): OverlayController = NoOpOverlayController
}

object EditionExecutionFactory {
    fun createEditionCapabilities(@Suppress("UNUSED_PARAMETER") context: Context): EditionCapabilities {
        return StandardEditionCapabilities()
    }
}
