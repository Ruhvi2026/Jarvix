package com.example.jarvix.di

import android.content.Context
import com.example.jarvix.device.adapter.AccessibilityDeviceAdapter
import com.example.jarvix.device.adapter.MobileRunBridgeAdapter
import com.example.jarvix.device.adapter.ShizukuDeviceAdapter
import com.example.jarvix.device.controller.ExecutionRouter

object EditionExecutionFactory {
    fun accessibilityAdapterOrNull(): AccessibilityDeviceAdapter? = null

    fun shizukuAdapterOrNull(): ShizukuDeviceAdapter? = null

    fun createExecutionRouter(
        context: Context,
        accessibilityAdapter: AccessibilityDeviceAdapter?,
        shizukuAdapter: ShizukuDeviceAdapter?,
        mobileRunBridgeAdapter: MobileRunBridgeAdapter
    ): ExecutionRouter {
        return ExecutionRouter(
            accessibilityAdapter = null,
            shizukuAdapter = null,
            mobileRunBridgeAdapter = mobileRunBridgeAdapter
        )
    }
}
