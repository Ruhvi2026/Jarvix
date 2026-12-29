package com.example.jarvix.device.stt

import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttError
import com.example.jarvix.domain.provider.SttResult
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

@OptIn(ExperimentalCoroutinesApi::class)
class WhisperSttProviderTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    private class FakeAudioRecorderAdapter(
        private val shouldStartSucceed: Boolean = true,
        private val sampleData: ByteArray = ByteArray(512) { 10 }
    ) : AudioRecorderAdapter {
        var isRecording: Boolean = false
        var isStopped: Boolean = false
        var isReleased: Boolean = false
        private var hasRead: Boolean = false

        override fun startRecording(): Boolean {
            if (shouldStartSucceed) {
                isRecording = true
                return true
            }
            return false
        }

        override fun read(buffer: ByteArray, offset: Int, sizeInBytes: Int): Int {
            if (!isRecording || hasRead) {
                return -1
            }
            val bytesToCopy = minOf(sizeInBytes, sampleData.size)
            System.arraycopy(sampleData, 0, buffer, offset, bytesToCopy)
            hasRead = true
            return bytesToCopy
        }

        override fun stop() {
            isRecording = false
            isStopped = true
        }

        override fun release() {
            isReleased = true
        }
    }

    private class FakeWhisperApiClient : WhisperApiClient {
        var lastEndpointUrl: String? = null
        var lastApiKey: String? = null
        var lastLanguage: String? = null
        var lastModel: String? = null
        var lastAudioData: ByteArray? = null

        var responseToReturn: WhisperApiResponse = WhisperApiResponse(
            isSuccess = true,
            text = "Hello Whisper test",
            confidence = 0.95f
        )

        override suspend fun transcribeAudio(
            endpointUrl: String,
            apiKey: String?,
            language: String?,
            model: String,
            audioData: ByteArray,
            fileName: String
        ): WhisperApiResponse {
            lastEndpointUrl = endpointUrl
            lastApiKey = apiKey
            lastLanguage = language
            lastModel = model
            lastAudioData = audioData
            return responseToReturn
        }
    }

    private lateinit var fakeApiClient: FakeWhisperApiClient
    private lateinit var provider: WhisperSttProvider

    @Before
    fun setUp() {
        fakeApiClient = FakeWhisperApiClient()
        provider = WhisperSttProvider(
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            apiKey = "sk-test-key",
            language = "en",
            model = "whisper-1",
            ioDispatcher = testDispatcher,
            audioRecorderFactory = { FakeAudioRecorderAdapter() },
            apiClient = fakeApiClient
        )
    }

    @Test
    fun testDefaultConstructorValues() {
        val defaultProvider = WhisperSttProvider(ioDispatcher = testDispatcher)
        assertEquals("https://api.openai.com/v1/audio/transcriptions", defaultProvider.endpointUrl)
        assertEquals("", defaultProvider.apiKey)
        assertEquals("en", defaultProvider.language)
        assertEquals("whisper-1", defaultProvider.model)
    }

    @Test
    fun testProviderMetadata() {
        assertEquals("whisper_stt", provider.getProviderId())
        assertEquals("Whisper Speech-To-Text Provider", provider.getProviderName())
    }

    @Test
    fun testIsAvailable() = runTest(testDispatcher) {
        val configuredProvider = WhisperSttProvider(
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            apiKey = "sk-valid-key",
            ioDispatcher = testDispatcher
        )
        assertTrue(configuredProvider.isAvailable())

        val unconfiguredKeyProvider = WhisperSttProvider(
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            apiKey = "",
            ioDispatcher = testDispatcher
        )
        assertFalse(unconfiguredKeyProvider.isAvailable())

        val blankEndpointProvider = WhisperSttProvider(
            endpointUrl = "",
            apiKey = "sk-valid-key",
            ioDispatcher = testDispatcher
        )
        assertFalse(blankEndpointProvider.isAvailable())

        val customCheckerProvider = WhisperSttProvider(
            endpointUrl = "https://custom.endpoint",
            apiKey = "sk-key",
            ioDispatcher = testDispatcher,
            availabilityChecker = { false }
        )
        assertFalse(customCheckerProvider.isAvailable())
    }

    @Test
    fun testUnconfiguredProvider_emitsConfigurationError() = runTest(testDispatcher) {
        var errorReceived: SttError? = null
        val callback = object : SttCallback {
            override fun onError(error: SttError) {
                errorReceived = error
            }
        }

        val unconfiguredProvider = WhisperSttProvider(
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            apiKey = "",
            ioDispatcher = testDispatcher
        )

        unconfiguredProvider.startListening("en-US", callback)
        assertNotNull(errorReceived)
        assertEquals(SttError.CODE_CONFIGURATION_ERROR, errorReceived?.code)
        assertTrue(errorReceived?.message?.contains("unconfigured") == true)
    }

    @Test
    fun testBlankEndpoint_emitsConfigurationError() = runTest(testDispatcher) {
        var errorReceived: SttError? = null
        val callback = object : SttCallback {
            override fun onError(error: SttError) {
                errorReceived = error
            }
        }

        val blankEndpointProvider = WhisperSttProvider(
            endpointUrl = "",
            apiKey = "sk-test",
            ioDispatcher = testDispatcher
        )

        blankEndpointProvider.startListening("en-US", callback)
        assertNotNull(errorReceived)
        assertEquals(SttError.CODE_CONFIGURATION_ERROR, errorReceived?.code)
    }

    @Test
    fun testGetSupportedLocales() = runTest(testDispatcher) {
        val locales = provider.getSupportedLocales()
        assertTrue(locales.contains("en"))
        assertTrue(locales.contains("en-US"))
        assertTrue(locales.contains("bn"))
        assertTrue(locales.contains("bn-IN"))
        assertTrue(locales.contains("hi"))
        assertTrue(locales.contains("es"))
    }

    @Test
    fun testLanguageIsoCodeResolution() {
        assertEquals("bn", resolveLanguageCode("bn-IN", "en"))
        assertEquals("bn", resolveLanguageCode("bn-BD", "en"))
        assertEquals("en", resolveLanguageCode("en-US", "bn"))
        assertEquals("hi", resolveLanguageCode(null, "hi"))
        assertEquals("es", resolveLanguageCode("   ", "es-ES"))
        assertNull(resolveLanguageCode(null, null))
        assertNull(resolveLanguageCode("", ""))
    }

    @Test
    fun testPcmToWavHeader() {
        val pcm = ByteArray(100) { 1 }
        val wav = pcmToWav(pcm, sampleRate = 16000, channels = 1, bitsPerSample = 16)

        assertEquals(144, wav.size)
        // Check RIFF header
        assertEquals('R'.code.toByte(), wav[0])
        assertEquals('I'.code.toByte(), wav[1])
        assertEquals('F'.code.toByte(), wav[2])
        assertEquals('F'.code.toByte(), wav[3])
        // Check WAVE header
        assertEquals('W'.code.toByte(), wav[8])
        assertEquals('A'.code.toByte(), wav[9])
        assertEquals('V'.code.toByte(), wav[10])
        assertEquals('E'.code.toByte(), wav[11])
        // Check data chunk header
        assertEquals('d'.code.toByte(), wav[36])
        assertEquals('a'.code.toByte(), wav[37])
        assertEquals('t'.code.toByte(), wav[38])
        assertEquals('a'.code.toByte(), wav[39])
    }

    @Test
    fun testCalculateRms() {
        val silentBuffer = ByteArray(100) { 0 }
        val silentRms = calculateRms(silentBuffer, silentBuffer.size)
        assertEquals(0f, silentRms, 0.001f)

        // 16-bit PCM buffer with sample value 1000
        val activeBuffer = ByteArray(20)
        for (i in 0 until 20 step 2) {
            activeBuffer[i] = (1000 and 0xFF).toByte()
            activeBuffer[i + 1] = ((1000 shr 8) and 0xFF).toByte()
        }
        val activeRms = calculateRms(activeBuffer, activeBuffer.size)
        assertTrue(activeRms > 0f)
    }

    @Test
    fun testParseWhisperJsonResponse() {
        val json = """{"text":"Hello from OpenAI Whisper API"}"""
        val parsed = parseWhisperJsonResponse(json)
        assertEquals("Hello from OpenAI Whisper API", parsed)

        val rawText = "<html>502 Bad Gateway</html>"
        assertEquals("", parseWhisperJsonResponse(rawText))
    }

    @Test
    fun testParseWhisperErrorResponse() {
        val jsonError = """{"error":{"message":"Invalid API key provided","type":"invalid_request_error"}}"""
        val parsed = parseWhisperErrorResponse(jsonError)
        assertEquals("Invalid API key provided", parsed)

        val rawError = "Internal Server Error"
        assertEquals("Internal Server Error", parseWhisperErrorResponse(rawError))
    }

    @Test
    fun testStartListening_failedRecorder_callsOnError() = runTest(testDispatcher) {
        var errorReceived: SttError? = null
        val callback = object : SttCallback {
            override fun onError(error: SttError) {
                errorReceived = error
            }
        }

        val failingRecorderProvider = WhisperSttProvider(
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            apiKey = "sk-test",
            ioDispatcher = testDispatcher,
            audioRecorderFactory = { FakeAudioRecorderAdapter(shouldStartSucceed = false) },
            apiClient = fakeApiClient
        )

        failingRecorderProvider.startListening("en-US", callback)

        assertNotNull(errorReceived)
        assertEquals(-1, errorReceived?.code)
        assertTrue(errorReceived?.message?.contains("Failed to initialize or start AudioRecord") == true)
    }

    @Test
    fun testListeningLifecycle_successTranscription() = runTest(testDispatcher) {
        var audioLevelReceived = 0f
        var partialTextReceived: String? = null
        var finalResultReceived: SttResult? = null

        val callback = object : SttCallback {
            override fun onAudioLevelChanged(levelRms: Float) {
                audioLevelReceived = levelRms
            }

            override fun onPartialResult(partialText: String) {
                partialTextReceived = partialText
            }

            override fun onFinalResult(result: SttResult) {
                finalResultReceived = result
            }
        }

        val fakeRecorder = FakeAudioRecorderAdapter()
        val testProvider = WhisperSttProvider(
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            apiKey = "sk-secret-123",
            language = "bn",
            model = "whisper-1",
            ioDispatcher = testDispatcher,
            audioRecorderFactory = { fakeRecorder },
            apiClient = fakeApiClient
        )

        testProvider.startListening("bn-IN", callback)
        assertTrue(fakeRecorder.isRecording)
        assertTrue(audioLevelReceived > 0f)

        testProvider.stopListening()
        assertTrue(fakeRecorder.isStopped)
        assertTrue(fakeRecorder.isReleased)

        assertEquals("Processing speech with Whisper...", partialTextReceived)
        assertNotNull(finalResultReceived)
        assertEquals("Hello Whisper test", finalResultReceived?.text)
        assertEquals(0.95f, finalResultReceived?.confidence ?: 0f, 0.001f)

        // Verify API request arguments passed to client
        assertEquals("https://api.openai.com/v1/audio/transcriptions", fakeApiClient.lastEndpointUrl)
        assertEquals("sk-secret-123", fakeApiClient.lastApiKey)
        assertEquals("bn", fakeApiClient.lastLanguage)
        assertEquals("whisper-1", fakeApiClient.lastModel)
        assertNotNull(fakeApiClient.lastAudioData)
        assertTrue((fakeApiClient.lastAudioData?.size ?: 0) > 44)
    }

    @Test
    fun testListeningLifecycle_api401Error_mapsToConfigurationError() = runTest(testDispatcher) {
        var errorReceived: SttError? = null
        val callback = object : SttCallback {
            override fun onError(error: SttError) {
                errorReceived = error
            }
        }

        fakeApiClient.responseToReturn = WhisperApiResponse(
            isSuccess = false,
            errorCode = 401,
            errorDetails = "Unauthorized: Invalid API key"
        )

        val testProvider = WhisperSttProvider(
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            apiKey = "sk-test",
            ioDispatcher = testDispatcher,
            audioRecorderFactory = { FakeAudioRecorderAdapter() },
            apiClient = fakeApiClient
        )

        testProvider.startListening("en-US", callback)
        testProvider.stopListening()

        assertNotNull(errorReceived)
        assertEquals(SttError.CODE_CONFIGURATION_ERROR, errorReceived?.code)
        assertEquals("Unauthorized: Invalid API key", errorReceived?.message)
    }

    @Test
    fun testListeningLifecycle_api503Error_mapsToProviderUnavailable() = runTest(testDispatcher) {
        var errorReceived: SttError? = null
        val callback = object : SttCallback {
            override fun onError(error: SttError) {
                errorReceived = error
            }
        }

        fakeApiClient.responseToReturn = WhisperApiResponse(
            isSuccess = false,
            errorCode = 503,
            errorDetails = "Service Unavailable"
        )

        val testProvider = WhisperSttProvider(
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            apiKey = "sk-test",
            ioDispatcher = testDispatcher,
            audioRecorderFactory = { FakeAudioRecorderAdapter() },
            apiClient = fakeApiClient
        )

        testProvider.startListening("en-US", callback)
        testProvider.stopListening()

        assertNotNull(errorReceived)
        assertEquals(SttError.CODE_PROVIDER_UNAVAILABLE, errorReceived?.code)
        assertEquals("Service Unavailable", errorReceived?.message)
    }

    @Test
    fun testCancelListening_clearsStateWithoutCallback() = runTest(testDispatcher) {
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

        val fakeRecorder = FakeAudioRecorderAdapter()
        val testProvider = WhisperSttProvider(
            endpointUrl = "https://api.openai.com/v1/audio/transcriptions",
            apiKey = "sk-test",
            ioDispatcher = testDispatcher,
            audioRecorderFactory = { fakeRecorder },
            apiClient = fakeApiClient
        )

        testProvider.startListening("en-US", callback)
        testProvider.cancelListening()

        assertTrue(fakeRecorder.isStopped)
        assertTrue(fakeRecorder.isReleased)
        assertNull(finalResultReceived)
        assertNull(errorReceived)
    }

    @Test
    fun testRuntimeConfigurationUpdates() = runTest(testDispatcher) {
        provider.endpointUrl = "http://10.0.2.2:8000/v1/audio/transcriptions"
        provider.apiKey = "custom-local-key"
        provider.language = "hi"
        provider.model = "whisper-medium"

        val callback = object : SttCallback {}
        provider.startListening(null, callback)
        provider.stopListening()

        assertEquals("http://10.0.2.2:8000/v1/audio/transcriptions", fakeApiClient.lastEndpointUrl)
        assertEquals("custom-local-key", fakeApiClient.lastApiKey)
        assertEquals("hi", fakeApiClient.lastLanguage)
        assertEquals("whisper-medium", fakeApiClient.lastModel)
    }

    @Test
    fun testDynamicConfigurationUpdatesAvailability() = runTest(testDispatcher) {
        val defaultProvider = WhisperSttProvider(ioDispatcher = testDispatcher)
        // Default constructor has OpenAI endpoint and blank API key -> unavailable
        assertFalse(defaultProvider.isAvailable())

        // Dynamically set API key -> available
        defaultProvider.apiKey = "sk-dynamic-key"
        assertTrue(defaultProvider.isAvailable())

        // Dynamically change to local loopback URL with blank API key -> available
        defaultProvider.endpointUrl = "http://127.0.0.1:8080/inference"
        defaultProvider.apiKey = ""
        assertTrue(defaultProvider.isAvailable())

        // Dynamically change to blank endpoint URL -> unavailable
        defaultProvider.endpointUrl = "   "
        assertFalse(defaultProvider.isAvailable())

        // Non-HTTPS non-loopback endpoint URL -> unavailable & rejected on startListening
        defaultProvider.endpointUrl = "http://remote.example.com/v1/audio/transcriptions"
        defaultProvider.apiKey = "sk-key"
        assertFalse(defaultProvider.isAvailable())

        var configError: SttError? = null
        defaultProvider.startListening("en-US", object : SttCallback {
            override fun onError(error: SttError) {
                configError = error
            }
        })
        assertNotNull(configError)
        assertEquals(SttError.CODE_CONFIGURATION_ERROR, configError?.code)
    }
}
