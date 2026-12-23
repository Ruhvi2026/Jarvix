package com.example.jarvix.device.stt

import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttError
import com.example.jarvix.domain.provider.SttProvider
import com.example.jarvix.domain.provider.SttResult
import com.example.jarvix.domain.provider.fake.FakeSttProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [SttManager].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SttManagerTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    private class FailingSttProvider(
        private val id: String = "failing_stt_provider",
        private val name: String = "Failing STT Provider",
        var supportedLocales: List<String> = listOf("en-US", "bn-IN")
    ) : SttProvider {

        var startListeningCallCount = 0

        override fun getProviderId(): String = id
        override fun getProviderName(): String = name
        override suspend fun isAvailable(): Boolean = true
        override suspend fun getSupportedLocales(): List<String> = supportedLocales

        override suspend fun startListening(locale: String?, callback: SttCallback) {
            startListeningCallCount++
            callback.onError(SttError.ProviderUnavailable("Failing provider error"))
        }

        override suspend fun stopListening() {}
        override suspend fun cancelListening() {}
    }

    private lateinit var fakeGoogle: FakeSttProvider
    private lateinit var fakeNative: FakeSttProvider
    private lateinit var fakeWhisper: FakeSttProvider
    private lateinit var manager: SttManager

    @Before
    fun setUp() {
        fakeGoogle = FakeSttProvider(
            id = "google_voice_stt",
            name = "Google Voice STT",
            available = true,
            supportedLocalesList = listOf("en-US", "en-IN", "bn-IN", "hi-IN"),
            simulatedTextResult = "Result from Google"
        )

        fakeNative = FakeSttProvider(
            id = "android_native_stt",
            name = "Android Native STT",
            available = true,
            supportedLocalesList = listOf("en-US", "en-IN", "bn-IN"),
            simulatedTextResult = "Result from Native"
        )

        fakeWhisper = FakeSttProvider(
            id = "whisper_stt",
            name = "Whisper STT",
            available = true,
            supportedLocalesList = listOf("en", "en-US", "bn", "bn-IN", "bn-BD", "hi"),
            simulatedTextResult = "Result from Whisper"
        )

        manager = SttManager(
            providers = listOf(fakeGoogle, fakeNative, fakeWhisper),
            ioDispatcher = testDispatcher
        )
    }

    @Test
    fun testGetAvailableProviders_filtersUnavailable() = runTest(testDispatcher) {
        fakeGoogle.available = false
        val available = manager.getAvailableProviders()
        assertEquals(2, available.size)
        assertTrue(available.none { it.getProviderId() == "google_voice_stt" })
    }

    @Test
    fun testLanguageRouting_bengaliExactMatch() = runTest(testDispatcher) {
        val candidates = manager.getCandidateProviders("bn-IN")
        assertEquals(3, candidates.size)
        val selected = manager.selectProviderForLocale("bn-IN")
        assertNotNull(selected)
    }

    @Test
    fun testLanguageRouting_bengaliBangladesh_prefersExactMatchWhisper() = runTest(testDispatcher) {
        val candidates = manager.getCandidateProviders("bn-BD")
        assertNotNull(candidates)
        assertTrue(candidates.isNotEmpty())
        // Whisper has exact match for bn-BD, whereas Google/Native have bn-IN
        assertEquals("whisper_stt", candidates.first().getProviderId())
    }

    @Test
    fun testPreferredProviderId_overridesPriority() = runTest(testDispatcher) {
        manager.setPreferredProviderId("whisper_stt")
        assertEquals("whisper_stt", manager.getPreferredProviderId())

        val candidates = manager.getCandidateProviders("bn-IN")
        assertEquals("whisper_stt", candidates.first().getProviderId())
    }

    @Test
    fun testStartListening_successfulFirstProvider() = runTest(testDispatcher) {
        var finalResultReceived: SttResult? = null
        val callback = object : SttCallback {
            override fun onFinalResult(result: SttResult) {
                finalResultReceived = result
            }
        }

        manager.startListening("bn-IN", callback)
        assertNotNull(finalResultReceived)
        assertEquals("Result from Google", finalResultReceived?.text)
        assertEquals(fakeGoogle, manager.getActiveProvider())
    }

    @Test
    fun testAutomaticFallback_whenFirstProviderFails() = runTest(testDispatcher) {
        val failingProvider = FailingSttProvider(id = "failing_stt")

        val fallbackManager = SttManager(
            providers = listOf(failingProvider, fakeNative),
            ioDispatcher = testDispatcher
        )

        var finalResultReceived: SttResult? = null
        var errorReceived: SttError? = null

        val callback = object : SttCallback {
            override fun onFinalResult(result: SttResult) {
                finalResultReceived = result
            }

            override fun onError(error: SttError) {
                errorReceived = error
            }
        }

        fallbackManager.startListening("bn-IN", callback)

        assertEquals(1, failingProvider.startListeningCallCount)
        assertNull(errorReceived)
        assertNotNull(finalResultReceived)
        assertEquals("Result from Native", finalResultReceived?.text)
    }

    @Test
    fun testAllProvidersFailing_emitsError() = runTest(testDispatcher) {
        val failing1 = FailingSttProvider(id = "fail_1")
        val failing2 = FailingSttProvider(id = "fail_2")

        val failingManager = SttManager(
            providers = listOf(failing1, failing2),
            ioDispatcher = testDispatcher
        )

        var errorReceived: SttError? = null
        val callback = object : SttCallback {
            override fun onError(error: SttError) {
                errorReceived = error
            }
        }

        failingManager.startListening("en-US", callback)

        assertNotNull(errorReceived)
        assertEquals(SttError.CODE_PROVIDER_UNAVAILABLE, errorReceived?.code)
    }

    @Test
    fun testStopAndCancelListening_delegatesToActiveProvider() = runTest(testDispatcher) {
        val callback = object : SttCallback {}
        manager.startListening("en-US", callback)
        assertNotNull(manager.getActiveProvider())

        manager.stopListening()
        manager.cancelListening()
        assertNull(manager.getActiveProvider())
    }

    @Test
    fun testForceOffline_filtersOnlineOnlyProviders() = runTest(testDispatcher) {
        assertFalse(manager.isForceOffline())
        assertEquals(3, manager.getAvailableProviders().size)

        manager.setForceOffline(true)
        assertTrue(manager.isForceOffline())

        val availableOffline = manager.getAvailableProviders()
        assertEquals(1, availableOffline.size)
        assertTrue(availableOffline.none { it.getProviderId() == "google_voice_stt" })
        assertTrue(availableOffline.none { it.getProviderId() == "whisper_stt" })
        assertTrue(availableOffline.any { it.getProviderId() == "android_native_stt" })
    }
}
