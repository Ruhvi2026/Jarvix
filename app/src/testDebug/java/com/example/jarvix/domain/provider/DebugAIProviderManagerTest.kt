package com.example.jarvix.domain.provider

import com.example.jarvix.di.createDefaultProviderManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugAIProviderManagerTest {

    @Test
    fun defaultProviderManager_registersLocalOnDeviceInDebugAndHonorsHealth() = runTest {
        val defaultManager = createDefaultProviderManager()

        assertEquals(3, defaultManager.getSttProviders().size)
        assertEquals(2, defaultManager.getLlmProviders().size)

        assertEquals("android_native_stt", defaultManager.getActiveSttProvider()?.getProviderId())
        assertEquals("cloud_gateway", defaultManager.getActiveLlmProvider()?.getProviderId())

        assertTrue(defaultManager.setActiveLlmProvider("local_on_device"))
        assertEquals("local_on_device", defaultManager.getActiveLlmProvider()?.getProviderId())

        val healthMap = defaultManager.getHealthStatus()
        assertEquals(5, healthMap.size)
        assertFalse(healthMap["cloud_gateway"]!!.isAvailable)
        assertFalse(healthMap["local_on_device"]!!.isAvailable)

        val cloudProvider = defaultManager.getLlmProviders().filterIsInstance<CloudGatewayLlmProvider>().first()
        cloudProvider.apiKey = "test-key"
        val updatedHealthMap = defaultManager.getHealthStatus()
        assertTrue(updatedHealthMap["cloud_gateway"]!!.isAvailable)
        assertFalse(updatedHealthMap["local_on_device"]!!.isAvailable)
    }
}
