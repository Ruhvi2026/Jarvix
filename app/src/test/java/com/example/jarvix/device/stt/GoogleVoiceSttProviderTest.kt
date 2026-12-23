package com.example.jarvix.device.stt

import android.content.ComponentName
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
class GoogleVoiceSttProviderTest {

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
    private lateinit var provider: GoogleVoiceSttProvider

    @Before
    fun setUp() {
        provider = GoogleVoiceSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            googleComponentChecker = { _, _ -> true },
            isRecognitionAvailableCheck = { true },
            defaultLocaleSupplier = { Locale.US }
        )
    }

    @Test
    fun testProviderMetadata() {
        assertEquals("google_voice_stt", provider.getProviderId())
        assertEquals("Google Voice Speech Recognizer", provider.getProviderName())
    }

    @Test
    fun testIsAvailable() = runTest(testDispatcher) {
        val availableProvider = GoogleVoiceSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            isRecognitionAvailableCheck = { true }
        )
        assertTrue(availableProvider.isAvailable())

        val unavailableProvider = GoogleVoiceSttProvider(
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
        assertTrue(locales.contains("es-ES"))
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
            99 to "Unknown Google STT error (code 99)"
        )

        for ((code, expectedMsg) in expectedMappings) {
            val error = provider.mapErrorCodeToSttError(code)
            assertEquals(code, error.code)
            assertEquals(expectedMsg, error.message)
        }
    }

    @Test
    fun testStartListening_withGoogleComponentAvailable() = runTest(testDispatcher) {
        var requestedComponent: ComponentName? = null
        val fakeAdapter = FakeSpeechRecognizerAdapter()

        val googleProvider = GoogleVoiceSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            googleComponentChecker = { _, _ -> true },
            isRecognitionAvailableCheck = { true },
            recognizerAdapterFactory = { _, comp ->
                requestedComponent = comp
                fakeAdapter
            },
            defaultLocaleSupplier = { Locale.US }
        )

        val callback = object : SttCallback {}
        googleProvider.startListening("bn-IN", callback)

        assertNotNull(requestedComponent)
        assertTrue(googleProvider.isUsingGoogleComponent())
        assertTrue(fakeAdapter.isListening)
        assertNotNull(fakeAdapter.startedIntent)
    }

    @Test
    fun testStartListening_googleComponentUnavailable_degradesToSystemRecognizer() = runTest(testDispatcher) {
        var requestedComponent: ComponentName? = ComponentName("dummy", "dummy")
        val fakeAdapter = FakeSpeechRecognizerAdapter()

        val fallbackProvider = GoogleVoiceSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            googleComponentChecker = { _, _ -> false },
            isRecognitionAvailableCheck = { true },
            recognizerAdapterFactory = { _, comp ->
                requestedComponent = comp
                fakeAdapter
            },
            defaultLocaleSupplier = { Locale.US }
        )

        val callback = object : SttCallback {}
        fallbackProvider.startListening("en-US", callback)

        assertEquals(null, requestedComponent)
        assertFalse(fallbackProvider.isUsingGoogleComponent())
        assertTrue(fakeAdapter.isListening)
        assertNotNull(fakeAdapter.startedIntent)
    }

    @Test
    fun testStartListening_googleComponentCreationFails_degradesToSystemRecognizer() = runTest(testDispatcher) {
        val fakeSystemAdapter = FakeSpeechRecognizerAdapter()

        val faultProvider = GoogleVoiceSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            googleComponentChecker = { _, _ -> true },
            isRecognitionAvailableCheck = { true },
            recognizerAdapterFactory = { _, comp ->
                if (comp != null) {
                    throw IllegalStateException("Failed to bind to Google component")
                } else {
                    fakeSystemAdapter
                }
            },
            defaultLocaleSupplier = { Locale.US }
        )

        val callback = object : SttCallback {}
        faultProvider.startListening("hi-IN", callback)

        assertFalse(faultProvider.isUsingGoogleComponent())
        assertTrue(fakeSystemAdapter.isListening)
        assertNotNull(fakeSystemAdapter.startedIntent)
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
            stringArrayLists = mapOf(SpeechRecognizer.RESULTS_RECOGNITION to arrayListOf("partial query", "alternate"))
        )
        val providerWithExtractor = GoogleVoiceSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            bundleExtractor = fakeExtractor
        )

        val listener = providerWithExtractor.createRecognitionListener(callback)
        val bundle = Bundle()

        listener.onPartialResults(bundle)
        assertEquals("partial query", partialTextReceived)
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
            stringArrayLists = mapOf(SpeechRecognizer.RESULTS_RECOGNITION to arrayListOf("Google Voice Input", "Google Voice", "Voice Input")),
            floatArrays = mapOf(SpeechRecognizer.CONFIDENCE_SCORES to floatArrayOf(0.98f, 0.85f, 0.75f))
        )
        val providerWithExtractor = GoogleVoiceSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            bundleExtractor = fakeExtractor
        )

        val listener = providerWithExtractor.createRecognitionListener(callback)
        val bundle = Bundle()

        listener.onResults(bundle)
        assertNotNull(finalResultReceived)
        assertEquals("Google Voice Input", finalResultReceived?.text)
        assertEquals(0.98f, finalResultReceived?.confidence ?: 0f, 0.001f)
        assertEquals(listOf("Google Voice", "Voice Input"), finalResultReceived?.alternates)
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
        listener.onRmsChanged(18.2f)
        assertEquals(18.2f, audioLevelReceived, 0.001f)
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

        val testProvider = GoogleVoiceSttProvider(
            context = fakeContext,
            mainDispatcher = testDispatcher,
            googleComponentChecker = { _, _ -> true },
            isRecognitionAvailableCheck = { true },
            recognizerAdapterFactory = { _, _ -> fakeAdapter },
            defaultLocaleSupplier = { Locale.US }
        )

        val callback = object : SttCallback {}

        testProvider.startListening("bn-IN", callback)
        assertNotNull(fakeAdapter.listener)
        assertTrue(fakeAdapter.isListening)

        testProvider.stopListening()
        assertFalse(fakeAdapter.isListening)

        testProvider.cancelListening()
        assertTrue(fakeAdapter.isCancelled)
        assertTrue(fakeAdapter.isDestroyed)
    }
}
