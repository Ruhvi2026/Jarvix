package com.example.jarvix.device.stt

import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttError
import com.example.jarvix.domain.provider.SttResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidNativeSttProviderTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    private class FakeContext : ContextWrapper(null)

    private class FakeBundleExtractor(
        private val stringArrayLists: Map<String, ArrayList<String>> = emptyMap(),
        private val floatArrays: Map<String, FloatArray> = emptyMap()
    ) : BundleExtractor {
        override fun getStringArrayList(bundle: Bundle?, key: String): ArrayList<String>? {
            return stringArrayLists[key]
        }

        override fun getFloatArray(bundle: Bundle?, key: String): FloatArray? {
            return floatArrays[key]
        }
    }

    private class FakeSpeechRecognizerAdapter : SpeechRecognizerAdapter {
        var listener: RecognitionListener? = null
        var startedIntent: Intent? = null
        var isListening: Boolean = false
        var isCancelled: Boolean = false
        var isDestroyed: Boolean = false

        override fun setRecognitionListener(listener: RecognitionListener) {
            this.listener = listener
        }

        override fun startListening(intent: Intent) {
            this.startedIntent = intent
            this.isListening = true
        }

        override fun stopListening() {
            this.isListening = false
        }

        override fun cancel() {
            this.isCancelled = true
            this.isListening = false
        }

        override fun destroy() {
            this.isDestroyed = true
        }
    }

    private val fakeContext = FakeContext()
    private lateinit var provider: AndroidNativeSttProvider

    @Before
    fun setUp() {
        provider = AndroidNativeSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            isRecognitionAvailableCheck = { true },
            defaultLocaleSupplier = { Locale.US }
        )
    }

    @Test
    fun testProviderMetadata() {
        assertEquals("android_native_stt", provider.getProviderId())
        assertEquals("Android Native Speech Recognizer", provider.getProviderName())
    }

    @Test
    fun testIsAvailable() = runTest(testDispatcher) {
        val availableProvider = AndroidNativeSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            isRecognitionAvailableCheck = { true }
        )
        assertTrue(availableProvider.isAvailable())

        val unavailableProvider = AndroidNativeSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            isRecognitionAvailableCheck = { false }
        )
        assertFalse(unavailableProvider.isAvailable())
    }

    @Test
    fun testGetSupportedLocales() = runTest(testDispatcher) {
        val locales = provider.getSupportedLocales()
        assertTrue(locales.contains("en-US"))
        assertTrue(locales.contains("en-IN"))
        assertTrue(locales.contains("bn-IN"))
        assertTrue(locales.contains("hi-IN"))
    }

    @Test
    fun testLocaleMapping() {
        assertEquals("bn-IN", provider.resolveLocale("bn-IN"))
        assertEquals("en-US", provider.resolveLocale("en-US"))
        assertEquals("en-IN", provider.resolveLocale("en-IN"))
        assertEquals("en-US", provider.resolveLocale(null))
        assertEquals("en-US", provider.resolveLocale("   "))
    }

    @Test
    fun testBuildRecognizerParams() {
        val params = provider.buildRecognizerParams("bn-IN")
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, params.action)
        assertEquals(RecognizerIntent.LANGUAGE_MODEL_FREE_FORM, params.languageModel)
        assertEquals("bn-IN", params.locale)
        assertTrue(params.partialResults)
        assertEquals(5, params.maxResults)
    }

    @Test
    fun testErrorCodeTranslation() {
        val expectedMappings = mapOf(
            SpeechRecognizer.ERROR_AUDIO to "Audio recording error",
            SpeechRecognizer.ERROR_CLIENT to "Client side error",
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS to "Insufficient permissions",
            SpeechRecognizer.ERROR_NETWORK to "Network error",
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT to "Network timeout",
            SpeechRecognizer.ERROR_NO_MATCH to "No match found",
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY to "Recognition service busy",
            SpeechRecognizer.ERROR_SERVER to "Server side error",
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT to "No speech input timeout",
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS to "Too many requests",
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED to "Server disconnected",
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED to "Language not supported",
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE to "Language unavailable",
            99 to "Unknown STT error (code 99)"
        )

        for ((code, expectedMsg) in expectedMappings) {
            val error = provider.mapErrorCodeToSttError(code)
            assertEquals(code, error.code)
            assertEquals(expectedMsg, error.message)
        }
    }

    @Test
    fun testRecognitionListenerCallbacks_partialResults() {
        var partialTextReceived: String? = null
        val callback = object : SttCallback {
            override fun onPartialResult(partialText: String) {
                partialTextReceived = partialText
            }
        }

        val fakeExtractor = FakeBundleExtractor(
            stringArrayLists = mapOf(SpeechRecognizer.RESULTS_RECOGNITION to arrayListOf("amar sonar bangla", "alternate"))
        )
        val providerWithExtractor = AndroidNativeSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            bundleExtractor = fakeExtractor
        )

        val listener = providerWithExtractor.createRecognitionListener(callback)
        val bundle = Bundle()

        listener.onPartialResults(bundle)
        assertEquals("amar sonar bangla", partialTextReceived)
    }

    @Test
    fun testRecognitionListenerCallbacks_finalResults() {
        var finalResultReceived: SttResult? = null
        val callback = object : SttCallback {
            override fun onFinalResult(result: SttResult) {
                finalResultReceived = result
            }
        }

        val fakeExtractor = FakeBundleExtractor(
            stringArrayLists = mapOf(SpeechRecognizer.RESULTS_RECOGNITION to arrayListOf("Hello Jarvix", "Hello Jarvis", "Hi Jarvix")),
            floatArrays = mapOf(SpeechRecognizer.CONFIDENCE_SCORES to floatArrayOf(0.95f, 0.80f, 0.70f))
        )
        val providerWithExtractor = AndroidNativeSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            bundleExtractor = fakeExtractor
        )

        val listener = providerWithExtractor.createRecognitionListener(callback)
        val bundle = Bundle()

        listener.onResults(bundle)
        assertNotNull(finalResultReceived)
        assertEquals("Hello Jarvix", finalResultReceived?.text)
        assertEquals(0.95f, finalResultReceived?.confidence ?: 0f, 0.001f)
        assertEquals(listOf("Hello Jarvis", "Hi Jarvix"), finalResultReceived?.alternates)
    }

    @Test
    fun testRecognitionListenerCallbacks_audioLevelChanged() {
        var audioLevelReceived = 0.0f
        val callback = object : SttCallback {
            override fun onAudioLevelChanged(levelRms: Float) {
                audioLevelReceived = levelRms
            }
        }

        val listener = provider.createRecognitionListener(callback)
        listener.onRmsChanged(12.5f)
        assertEquals(12.5f, audioLevelReceived, 0.001f)
    }

    @Test
    fun testRecognitionListenerCallbacks_onError() {
        var errorReceived: SttError? = null
        val callback = object : SttCallback {
            override fun onError(error: SttError) {
                errorReceived = error
            }
        }

        val listener = provider.createRecognitionListener(callback)
        listener.onError(SpeechRecognizer.ERROR_NETWORK)

        assertNotNull(errorReceived)
        assertEquals(SpeechRecognizer.ERROR_NETWORK, errorReceived?.code)
        assertEquals("Network error", errorReceived?.message)
    }

    @Test
    fun testListeningLifecycle() = runTest(testDispatcher) {
        val fakeAdapter = FakeSpeechRecognizerAdapter()

        val testProvider = AndroidNativeSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            recognizerAdapterFactory = { fakeAdapter },
            isRecognitionAvailableCheck = { true },
            defaultLocaleSupplier = { Locale.US }
        )

        val callback = object : SttCallback {}

        testProvider.startListening("bn-IN", callback)
        assertNotNull(fakeAdapter.listener)
        assertTrue(fakeAdapter.isListening)

        val params = testProvider.buildRecognizerParams("bn-IN")
        assertEquals("bn-IN", params.locale)
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, params.action)

        testProvider.stopListening()
        assertFalse(fakeAdapter.isListening)

        testProvider.cancelListening()
        assertTrue(fakeAdapter.isCancelled)
        assertTrue(fakeAdapter.isDestroyed)
    }
}
