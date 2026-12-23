package com.example.jarvix.domain.provider

import com.example.jarvix.domain.provider.fake.FakeSttProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MockLlmProvider(
    private val id: String = "fake_llm",
    private val name: String = "Fake LLM",
    private val simulatedResponse: String = "Mock Mode Response",
    var available: Boolean = true
) : LlmProvider {
    override fun getProviderId(): String = id
    override fun getProviderName(): String = name
    override suspend fun isAvailable(): Boolean = available
    override suspend fun generateResponse(prompt: String, options: LlmOptions): String {
        return simulatedResponse
    }
    override suspend fun generateResponseStream(prompt: String, options: LlmOptions): Flow<LlmChunk> = flow {
        val parts = simulatedResponse.split(" ")
        for (i in parts.indices) {
            val text = if (i < parts.size - 1) parts[i] + " " else parts[i]
            emit(LlmChunk(text = text, isLast = i == parts.size - 1))
        }
    }
}

class AIProviderManagerTest {

    private lateinit var manager: DefaultAIProviderManager
    private lateinit var fakeStt1: FakeSttProvider
    private lateinit var fakeStt2: FakeSttProvider
    private lateinit var fakeLlm1: MockLlmProvider
    private lateinit var fakeLlm2: MockLlmProvider

    @Before
    fun setUp() {
        manager = DefaultAIProviderManager()
        fakeStt1 = FakeSttProvider(id = "stt_1", name = "STT One", simulatedTextResult = "Test speech")
        fakeStt2 = FakeSttProvider(id = "stt_2", name = "STT Two")
        fakeLlm1 = MockLlmProvider(id = "llm_1", name = "LLM One", simulatedResponse = "LLM response one")
        fakeLlm2 = MockLlmProvider(id = "llm_2", name = "LLM Two", simulatedResponse = "LLM response two")
    }

    @Test
    fun testRegisterAndGetActiveSttProvider() {
        assertNull(manager.getActiveSttProvider())
        assertTrue(manager.getSttProviders().isEmpty())

        manager.registerSttProvider(fakeStt1)
        assertEquals(1, manager.getSttProviders().size)
        assertEquals("stt_1", manager.getActiveSttProvider()?.getProviderId())

        manager.registerSttProvider(fakeStt2)
        assertEquals(2, manager.getSttProviders().size)
        assertEquals("stt_1", manager.getActiveSttProvider()?.getProviderId())
    }

    @Test
    fun testRegisterAndGetActiveLlmProvider() {
        assertNull(manager.getActiveLlmProvider())
        assertTrue(manager.getLlmProviders().isEmpty())

        manager.registerLlmProvider(fakeLlm1)
        assertEquals(1, manager.getLlmProviders().size)
        assertEquals("llm_1", manager.getActiveLlmProvider()?.getProviderId())

        manager.registerLlmProvider(fakeLlm2)
        assertEquals(2, manager.getLlmProviders().size)
        assertEquals("llm_1", manager.getActiveLlmProvider()?.getProviderId())
    }

    @Test
    fun testSwitchActiveProviders() {
        manager.registerSttProvider(fakeStt1)
        manager.registerSttProvider(fakeStt2)
        manager.registerLlmProvider(fakeLlm1)
        manager.registerLlmProvider(fakeLlm2)

        assertTrue(manager.setActiveSttProvider("stt_2"))
        assertEquals("stt_2", manager.getActiveSttProvider()?.getProviderId())

        assertFalse(manager.setActiveSttProvider("non_existent_stt"))
        assertEquals("stt_2", manager.getActiveSttProvider()?.getProviderId())

        assertTrue(manager.setActiveLlmProvider("llm_2"))
        assertEquals("llm_2", manager.getActiveLlmProvider()?.getProviderId())
    }

    @Test
    fun testUnregisterProviderUpdatesActive() {
        manager.registerSttProvider(fakeStt1)
        manager.registerSttProvider(fakeStt2)

        assertEquals("stt_1", manager.getActiveSttProvider()?.getProviderId())
        manager.unregisterSttProvider("stt_1")

        assertEquals(1, manager.getSttProviders().size)
        assertEquals("stt_2", manager.getActiveSttProvider()?.getProviderId())

        manager.unregisterSttProvider("stt_2")
        assertNull(manager.getActiveSttProvider())
        assertTrue(manager.getSttProviders().isEmpty())
    }

    @Test
    fun testHealthStatusQuery() = runTest {
        fakeStt1.available = true
        fakeStt2.available = false
        fakeLlm1.available = true

        manager.registerSttProvider(fakeStt1)
        manager.registerSttProvider(fakeStt2)
        manager.registerLlmProvider(fakeLlm1)

        val healthMap = manager.getHealthStatus()
        assertEquals(3, healthMap.size)

        val healthStt1 = healthMap["stt_1"]
        assertNotNull(healthStt1)
        assertTrue(healthStt1!!.isAvailable)
        assertEquals(ProviderType.STT, healthStt1.providerType)

        val healthStt2 = healthMap["stt_2"]
        assertNotNull(healthStt2)
        assertFalse(healthStt2!!.isAvailable)

        val healthLlm1 = healthMap["llm_1"]
        assertNotNull(healthLlm1)
        assertTrue(healthLlm1!!.isAvailable)
        assertEquals(ProviderType.LLM, healthLlm1.providerType)
    }

    @Test
    fun testFakeSttProviderFunctionality() = runTest {
        var partialResultReceived: String? = null
        var finalResultReceived: SttResult? = null
        var audioLevelReceived = 0f

        val callback = object : SttCallback {
            override fun onPartialResult(partialText: String) {
                partialResultReceived = partialText
            }

            override fun onFinalResult(result: SttResult) {
                finalResultReceived = result
            }

            override fun onAudioLevelChanged(levelRms: Float) {
                audioLevelReceived = levelRms
            }
        }

        fakeStt1.startListening(locale = "en-US", callback = callback)

        assertNotNull(partialResultReceived)
        assertNotNull(finalResultReceived)
        assertEquals("Test speech", finalResultReceived?.text)
        assertTrue(audioLevelReceived > 0f)
        assertTrue(fakeStt1.isAvailable())
        assertEquals(listOf("en-US", "es-ES", "fr-FR"), fakeStt1.getSupportedLocales())
    }

    @Test
    fun testFakeLlmProviderFunctionality() = runTest {
        val response = fakeLlm1.generateResponse("Hello")
        assertEquals("LLM response one", response)

        val streamChunks = fakeLlm1.generateResponseStream("Hello").toList()
        assertEquals(3, streamChunks.size)
        assertEquals("LLM ", streamChunks[0].text)
        assertFalse(streamChunks[0].isLast)
        assertEquals("response ", streamChunks[1].text)
        assertFalse(streamChunks[1].isLast)
        assertEquals("one", streamChunks[2].text)
        assertTrue(streamChunks[2].isLast)
    }

    @Test
    fun testDefaultProviderManagerInitializationAndSwitching() = runTest {
        val defaultManager = com.example.jarvix.di.createDefaultProviderManager()

        assertEquals(3, defaultManager.getSttProviders().size)
        assertEquals(2, defaultManager.getLlmProviders().size)

        assertEquals("android_native_stt", defaultManager.getActiveSttProvider()?.getProviderId())
        assertEquals("cloud_gateway", defaultManager.getActiveLlmProvider()?.getProviderId())

        assertTrue(defaultManager.setActiveSttProvider("google_voice_stt"))
        assertEquals("google_voice_stt", defaultManager.getActiveSttProvider()?.getProviderId())

        assertTrue(defaultManager.setActiveSttProvider("whisper_stt"))
        assertEquals("whisper_stt", defaultManager.getActiveSttProvider()?.getProviderId())

        assertTrue(defaultManager.setActiveLlmProvider("local_on_device"))
        assertEquals("local_on_device", defaultManager.getActiveLlmProvider()?.getProviderId())

        val healthMap = defaultManager.getHealthStatus()
        assertEquals(5, healthMap.size)
        // Both Cloud Gateway (no API key) and Local LLM (no model loaded) honestly report unavailable
        assertFalse(healthMap["cloud_gateway"]!!.isAvailable)
        assertFalse(healthMap["local_on_device"]!!.isAvailable)

        // When Cloud Gateway has an API key configured, cloud reports available (local still needs a model)
        val cloudProvider = defaultManager.getLlmProviders().filterIsInstance<CloudGatewayLlmProvider>().first()
        cloudProvider.apiKey = "test-key"
        val updatedHealthMap = defaultManager.getHealthStatus()
        assertTrue(updatedHealthMap["cloud_gateway"]!!.isAvailable)
        assertFalse(updatedHealthMap["local_on_device"]!!.isAvailable)
    }

    @Test
    fun testForceOfflineFallbackRouting() = runTest {
        val cloudLlm = MockLlmProvider(id = "cloud_gateway", name = "Cloud LLM", available = true)
        val localLlm = LocalOnDeviceLlmProvider(isModelDownloaded = true, isModelReady = true)
        val cloudStt = FakeSttProvider(id = "google_typer", name = "Google Typer", available = true)
        val nativeStt = FakeSttProvider(id = "system_native", name = "System Native", available = true)

        manager.registerLlmProvider(cloudLlm)
        manager.registerLlmProvider(localLlm)
        manager.registerSttProvider(cloudStt)
        manager.registerSttProvider(nativeStt)

        manager.setActiveLlmProvider("cloud_gateway")
        manager.setActiveSttProvider("google_typer")

        assertFalse(manager.isForceOffline())
        assertEquals("cloud_gateway", manager.getActiveLlmProvider()?.getProviderId())

        manager.setForceOffline(true)
        assertTrue(manager.isForceOffline())
        assertEquals("local_on_device", manager.getActiveLlmProvider()?.getProviderId())
        assertEquals("system_native", manager.getActiveSttProvider()?.getProviderId())

        val healthMap = manager.getHealthStatus()
        assertFalse(healthMap["cloud_gateway"]!!.isAvailable)
        assertTrue(healthMap["local_on_device"]!!.isAvailable)
    }

    @Test
    fun testEchoBugFix_missingApiKeyAndUnloadedLocalModelDoNotEchoPrompt() = runTest {
        val secretPrompt = "UNIQUE_USER_PROMPT_12345"

        val cloudNoKey = CloudGatewayLlmProvider(apiKey = null)
        assertFalse(cloudNoKey.isAvailable())
        val cloudError = try {
            cloudNoKey.generateResponse(secretPrompt)
            null
        } catch (e: IllegalStateException) {
            e
        }
        assertNotNull("Missing API key should fail explicitly", cloudError)
        val cloudResp = cloudError!!.message.orEmpty()
        assertFalse("Cloud fallback must not echo user prompt", cloudResp.contains(secretPrompt))
        assertTrue(cloudResp.contains("API key is not configured"))

        val localNotLoaded = LocalOnDeviceLlmProvider(isModelDownloaded = false, isModelReady = false)
        assertFalse(localNotLoaded.isAvailable())
        val localResp = localNotLoaded.generateResponse(secretPrompt)
        assertFalse("Local fallback must not echo user prompt", localResp.contains(secretPrompt))

        val fakeLlm = MockLlmProvider()
        assertTrue(fakeLlm.generateResponse(secretPrompt).contains("Mock Mode"))

        val emptyManager = DefaultAIProviderManager()
        emptyManager.registerLlmProvider(cloudNoKey)
        emptyManager.registerLlmProvider(localNotLoaded)
        assertNull(emptyManager.selectBestAvailableLlmProvider())
    }

    @Test
    fun testCloudGatewayUrlNormalization() {
        val url1 = CloudGatewayLlmProvider.normalizeChatUrl("https://integrate.api.nvidia.com/v1")
        assertEquals("https://integrate.api.nvidia.com/v1/chat/completions", url1)

        val url2 = CloudGatewayLlmProvider.normalizeChatUrl("https://integrate.api.nvidia.com/v1/chat/completions")
        assertEquals("https://integrate.api.nvidia.com/v1/chat/completions", url2)

        val url3 = CloudGatewayLlmProvider.normalizeChatUrl("https://api.openai.com/v1/")
        assertEquals("https://api.openai.com/v1/chat/completions", url3)
    }

    @Test
    fun testLlmOptionsModelNameSupport() {
        val options = LlmOptions(modelName = "meta/llama-3.3-70b-instruct")
        assertEquals("meta/llama-3.3-70b-instruct", options.modelName)
    }
}
