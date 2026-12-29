package com.example.jarvix.device.controller

import com.example.jarvix.device.adapter.AccessibilityDeviceAdapter
import com.example.jarvix.device.adapter.ShizukuDeviceAdapter
import org.junit.Assert.assertNull
import org.junit.Test

class PowerExecutionRouterTest {

    @Test
    fun getActiveAdapter_returnsNullWhenPowerAdaptersDisconnected() {
        val router = ExecutionRouter(
            accessibilityAdapter = AccessibilityDeviceAdapter(),
            shizukuAdapter = ShizukuDeviceAdapter()
        )
        assertNull(router.getActiveAdapter())
    }
}
