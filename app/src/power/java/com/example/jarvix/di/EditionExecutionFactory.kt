package com.example.jarvix.di

import android.content.Context
import com.example.jarvix.device.adapter.AccessibilityDeviceAdapter
import com.example.jarvix.device.adapter.MobileRunBridgeAdapter
import com.example.jarvix.device.adapter.ShizukuDeviceAdapter
import com.example.jarvix.device.controller.ExecutionRouter
import com.example.jarvix.domain.overlay.OverlayController
import com.example.jarvix.overlay.PowerOverlayController

object EditionExecutionFactory {
    fun accessibilityAdapterOrNull(): AccessibilityDeviceAdapter? = AccessibilityDeviceAdapter()

    fun shizukuAdapterOrNull(): ShizukuDeviceAdapter? = ShizukuDeviceAdapter()

    fun createOverlayController(context: Context): OverlayController = PowerOverlayController(context)

    fun createExecutionRouter(
        context: Context,
        accessibilityAdapter: AccessibilityDeviceAdapter?,
        shizukuAdapter: ShizukuDeviceAdapter?,
        mobileRunBridgeAdapter: MobileRunBridgeAdapter
    ): ExecutionRouter {
        return ExecutionRouter(
            accessibilityAdapter = accessibilityAdapter ?: AccessibilityDeviceAdapter(),
            shizukuAdapter = shizukuAdapter ?: ShizukuDeviceAdapter(),
            mobileRunBridgeAdapter = mobileRunBridgeAdapter
        )
    }
}
