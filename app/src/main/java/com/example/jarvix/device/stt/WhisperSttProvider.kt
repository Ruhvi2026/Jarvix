package com.example.jarvix.device.stt

import android.media.AudioFormat
import android.media.MediaRecorder
import com.example.jarvix.domain.provider.CloudGatewayLlmProvider
import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttError
import com.example.jarvix.domain.provider.SttProvider
import com.example.jarvix.domain.provider.SttResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sqrt

/**
 * Interface wrapping audio recording for unit testing and safe lifecycle execution.
 */
interface AudioRecorderAdapter {
    fun startRecording(): Boolean
    fun read(buffer: ByteArray, offset: Int, sizeInBytes: Int): Int
    fun stop()
    fun release()
}

/**
 * Real implementation delegating to Android [android.media.AudioRecord].
 */
class RealAudioRecorderAdapter(
    private val sampleRate: Int = 16000,
    private val channelConfig: Int = AudioFormat.CHANNEL_IN_MONO,
    private val audioFormat: Int = AudioFormat.ENCODING_PCM_16BIT
) : AudioRecorderAdapter {
    private var audioRecord: android.media.AudioRecord? = null

    override fun startRecording(): Boolean {
        return try {
            val minBufferSize = android.media.AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
            if (minBufferSize <= 0) return false
            val bufferSize = maxOf(minBufferSize, 2048)
            val recorder = android.media.AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize
            )
            if (recorder.state == android.media.AudioRecord.STATE_INITIALIZED) {
                audioRecord = recorder
                recorder.startRecording()
                true
            } else {
                recorder.release()
                false
            }
        } catch (_: SecurityException) {
            release()
            false
        } catch (_: Throwable) {
            release()
            false
        }
    }

    override fun read(buffer: ByteArray, offset: Int, sizeInBytes: Int): Int {
        return try {
            audioRecord?.read(buffer, offset, sizeInBytes) ?: -1
        } catch (_: Exception) {
            -1
        }
    }

    override fun stop() {
        try {
            audioRecord?.stop()
        } catch (_: Exception) {}
    }

    override fun release() {
        try {
            audioRecord?.release()
        } catch (_: Exception) {} finally {
            audioRecord = null
        }
    }
}

/**
 * Data response model for Whisper API requests.
 */
data class WhisperApiResponse(
    val isSuccess: Boolean,
    val text: String = "",
    val confidence: Float = 1.0f,
    val errorCode: Int = 0,
    val errorDetails: String? = null,
    val exception: Throwable? = null
)

/**
 * Client interface for performing Whisper API HTTP requests.
 */
interface WhisperApiClient {
    suspend fun transcribeAudio(
        endpointUrl: String,
        apiKey: String?,
        language: String?,
        model: String,
        audioData: ByteArray,
        fileName: String = "audio.wav"
    ): WhisperApiResponse
}

/**
 * Default implementation using [HttpURLConnection] for zero-dependency multipart HTTP POST requests.
 */
class RealWhisperApiClient : WhisperApiClient {
    override suspend fun transcribeAudio(
        endpointUrl: String,
        apiKey: String?,
        language: String?,
        model: String,
        audioData: ByteArray,
        fileName: String
    ): WhisperApiResponse = withContext(Dispatchers.IO) {
        val boundary = "---WhisperBoundary" + System.currentTimeMillis()
        val lineEnd = "\r\n"
        val twoHyphens = "--"
        val safeFileName = fileName.replace(Regex("[\\r\\n\"\\\\]"), "_")
        val safeModel = model.replace(Regex("[\\r\\n]"), "")
        val safeLanguage = language?.replace(Regex("[\\r\\n]"), "")
        var connection: HttpURLConnection? = null

        try {
            val url = URL(endpointUrl)
            connection = (url.openConnection() as HttpURLConnection).apply {
                doInput = true
                doOutput = true
                useCaches = false
                instanceFollowRedirects = false
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 30000
                if (!apiKey.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                }
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }

            DataOutputStream(connection.outputStream).use { outputStream ->
                fun writeUtf8(str: String) = outputStream.write(str.toByteArray(Charsets.UTF_8))

                // Add model parameter
                writeUtf8(twoHyphens + boundary + lineEnd)
                writeUtf8("Content-Disposition: form-data; name=\"model\"$lineEnd$lineEnd$safeModel$lineEnd")

                // Add language parameter if specified
                if (!safeLanguage.isNullOrBlank()) {
                    writeUtf8(twoHyphens + boundary + lineEnd)
                    writeUtf8("Content-Disposition: form-data; name=\"language\"$lineEnd$lineEnd$safeLanguage$lineEnd")
                }

                // Add audio file binary data
                writeUtf8(twoHyphens + boundary + lineEnd)
                writeUtf8("Content-Disposition: form-data; name=\"file\"; filename=\"$safeFileName\"$lineEnd")
                writeUtf8("Content-Type: audio/wav$lineEnd$lineEnd")
                outputStream.write(audioData)
                writeUtf8(lineEnd)

                // Close multipart boundary
                writeUtf8("$twoHyphens$boundary$twoHyphens$lineEnd")
                outputStream.flush()
            }

            val statusCode = connection.responseCode
            if (statusCode in 200..299) {
                val responseText = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val parsedText = parseWhisperJsonResponse(responseText)
                WhisperApiResponse(
                    isSuccess = true,
                    text = parsedText,
                    confidence = 0.95f
                )
            } else {
                val errorText = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "HTTP $statusCode"
                val parsedMsg = parseWhisperErrorResponse(errorText)
                WhisperApiResponse(
                    isSuccess = false,
                    errorCode = statusCode,
                    errorDetails = parsedMsg
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            WhisperApiResponse(
                isSuccess = false,
                errorCode = -1,
                errorDetails = e.message ?: "Network error connecting to Whisper endpoint",
                exception = e
            )
        } finally {
            connection?.disconnect()
        }
    }
}

/**
 * Utility function to convert raw PCM 16-bit 16kHz audio data into standard WAV format.
 */
fun pcmToWav(
    pcmData: ByteArray,
    sampleRate: Int = 16000,
    channels: Int = 1,
    bitsPerSample: Int = 16
): ByteArray {
    val totalAudioLen = pcmData.size.toLong()
    val totalDataLen = totalAudioLen + 36
    val byteRate = (sampleRate * channels * bitsPerSample / 8).toLong()

    val header = ByteArray(44)
    header[0] = 'R'.code.toByte()
    header[1] = 'I'.code.toByte()
    header[2] = 'F'.code.toByte()
    header[3] = 'F'.code.toByte()
    header[4] = (totalDataLen and 0xff).toByte()
    header[5] = ((totalDataLen shr 8) and 0xff).toByte()
    header[6] = ((totalDataLen shr 16) and 0xff).toByte()
    header[7] = ((totalDataLen shr 24) and 0xff).toByte()
    header[8] = 'W'.code.toByte()
    header[9] = 'A'.code.toByte()
    header[10] = 'V'.code.toByte()
    header[11] = 'E'.code.toByte()
    header[12] = 'f'.code.toByte()
    header[13] = 'm'.code.toByte()
    header[14] = 't'.code.toByte()
    header[15] = ' '.code.toByte()
    header[16] = 16 // Subchunk1Size for PCM
    header[17] = 0
    header[18] = 0
    header[19] = 0
    header[20] = 1 // AudioFormat = 1 (PCM)
    header[21] = 0
    header[22] = channels.toByte()
    header[23] = 0
    header[24] = (sampleRate and 0xff).toByte()
    header[25] = ((sampleRate shr 8) and 0xff).toByte()
    header[26] = ((sampleRate shr 16) and 0xff).toByte()
    header[27] = ((sampleRate shr 24) and 0xff).toByte()
    header[28] = (byteRate and 0xff).toByte()
    header[29] = ((byteRate shr 8) and 0xff).toByte()
    header[30] = ((byteRate shr 16) and 0xff).toByte()
    header[31] = ((byteRate shr 24) and 0xff).toByte()
    header[32] = (channels * bitsPerSample / 8).toByte() // Block align
    header[33] = 0
    header[34] = bitsPerSample.toByte()
    header[35] = 0
    header[36] = 'd'.code.toByte()
    header[37] = 'a'.code.toByte()
    header[38] = 't'.code.toByte()
    header[39] = 'a'.code.toByte()
    header[40] = (totalAudioLen and 0xff).toByte()
    header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
    header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
    header[43] = ((totalAudioLen shr 24) and 0xff).toByte()

    return header + pcmData
}

/**
 * Calculates RMS (Root Mean Square) audio level for 16-bit PCM little-endian buffer.
 */
fun calculateRms(buffer: ByteArray, readSize: Int): Float {
    if (readSize <= 0) return 0f
    var sum = 0.0
    var count = 0
    var i = 0
    while (i < readSize - 1) {
        val sample = (buffer[i].toInt() and 0xFF) or (buffer[i + 1].toInt() shl 8)
        val shortSample = sample.toShort()
        sum += shortSample.toDouble() * shortSample.toDouble()
        count++
        i += 2
    }
    if (count == 0) return 0f
    return sqrt(sum / count).toFloat()
}

/**
 * Utility function to parse JSON response from Whisper API for transcribed text.
 */
fun parseWhisperJsonResponse(json: String): String {
    val parsedFromJson = try {
        org.json.JSONObject(json).optString("text", "").takeIf { it.isNotBlank() }
    } catch (_: Throwable) {
        null
    }
    if (parsedFromJson != null) return parsedFromJson

    val textMatch = """"text"\s*:\s*"([^"]*)"""".toRegex().find(json)
    return textMatch?.groupValues?.get(1).orEmpty()
}

/**
 * Utility function to parse JSON error message from Whisper API response.
 */
fun parseWhisperErrorResponse(json: String): String {
    val parsedFromJson = try {
        val obj = org.json.JSONObject(json)
        if (obj.has("error")) {
            val errObj = obj.optJSONObject("error")
            (errObj?.optString("message")?.takeIf { it.isNotBlank() }
                ?: obj.optString("error").takeIf { it.isNotBlank() })
        } else {
            null
        }
    } catch (_: Throwable) {
        null
    }
    if (parsedFromJson != null) return parsedFromJson

    val errorMatch = """"message"\s*:\s*"([^"]*)"""".toRegex().find(json)
    return errorMatch?.groupValues?.get(1) ?: json.trim()
}

/**
 * Resolves language ISO code from locale string or default language.
 */
fun resolveLanguageCode(locale: String?, defaultLanguage: String?): String? {
    val target = locale?.takeIf { it.isNotBlank() } ?: defaultLanguage?.takeIf { it.isNotBlank() }
    return target?.trim()?.substringBefore("-")?.substringBefore("_")?.lowercase()
}

/**
 * Implementation of [SttProvider] that transcribes audio via OpenAI / self-hosted Whisper API endpoint.
 *
 * @property endpointUrl Configurable Whisper API endpoint URL (remote or local). Default: "https://api.openai.com/v1/audio/transcriptions".
 * @property apiKey Configurable API key for Authorization header. Default: "".
 * @property language Configurable default target language ISO code (e.g. "bn", "en"). Default: "en".
 * @property model Configurable model name (default "whisper-1").
 */
class WhisperSttProvider @JvmOverloads constructor(
    var endpointUrl: String = DEFAULT_ENDPOINT_URL,
    var apiKey: String = "",
    var language: String = DEFAULT_LANGUAGE,
    var model: String = DEFAULT_MODEL,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val audioRecorderFactory: () -> AudioRecorderAdapter = { RealAudioRecorderAdapter() },
    private val apiClient: WhisperApiClient = RealWhisperApiClient(),
    private val availabilityChecker: (() -> Boolean)? = null
) : SttProvider {

    companion object {
        const val DEFAULT_ENDPOINT_URL = "https://api.openai.com/v1/audio/transcriptions"
        const val DEFAULT_MODEL = "whisper-1"
        const val DEFAULT_LANGUAGE = "en"
    }

    private var sessionScope: CoroutineScope? = null
    private var currentRecorder: AudioRecorderAdapter? = null
    private var pcmOutputStream: ByteArrayOutputStream? = null
    private var activeCallback: SttCallback? = null
    private var activeLanguageCode: String? = null

    @Volatile
    private var isListeningState: Boolean = false

    @Volatile
    private var isStopRequested: Boolean = false

    override fun getProviderId(): String = "whisper_stt"

    override fun getProviderName(): String = "Whisper Speech-To-Text Provider"

    override suspend fun isAvailable(): Boolean = withContext(ioDispatcher) {
        if (availabilityChecker != null) {
            return@withContext availabilityChecker.invoke()
        }
        if (endpointUrl.isBlank()) return@withContext false
        if (!CloudGatewayLlmProvider.isAllowedEndpointUrl(endpointUrl)) return@withContext false
        if (endpointUrl.contains("openai.com") && apiKey.isBlank()) return@withContext false
        true
    }

    override suspend fun getSupportedLocales(): List<String> {
        return listOf(
            "en", "en-US", "en-IN", "bn", "bn-IN", "bn-BD", "hi", "hi-IN",
            "es", "es-ES", "fr", "fr-FR", "de", "de-DE", "zh", "zh-CN",
            "ja", "ja-JP", "ar", "ar-SA"
        )
    }

    override suspend fun startListening(locale: String?, callback: SttCallback) {
        withContext(ioDispatcher) {
            cancelListeningInternal()

            if (endpointUrl.isBlank()) {
                callback.onError(SttError.ConfigurationError("Whisper endpoint URL is blank"))
                return@withContext
            }

            if (!CloudGatewayLlmProvider.isAllowedEndpointUrl(endpointUrl)) {
                callback.onError(SttError.ConfigurationError("Whisper endpoint must use HTTPS (or HTTP loopback for local testing)"))
                return@withContext
            }

            if (endpointUrl.contains("openai.com") && apiKey.isBlank()) {
                callback.onError(SttError.ConfigurationError("Whisper API key is unconfigured"))
                return@withContext
            }

            if (!isAvailable()) {
                callback.onError(SttError.ProviderUnavailable("Whisper STT provider is unavailable"))
                return@withContext
            }

            activeCallback = callback
            activeLanguageCode = resolveLanguageCode(locale, language)
            pcmOutputStream = ByteArrayOutputStream()
            isListeningState = true
            isStopRequested = false

            val recorder = audioRecorderFactory()
            currentRecorder = recorder

            if (!recorder.startRecording()) {
                isListeningState = false
                callback.onError(
                    SttError(
                        code = -1,
                        message = "Failed to initialize or start AudioRecord"
                    )
                )
                return@withContext
            }

            val scope = CoroutineScope(ioDispatcher + Job())
            sessionScope = scope

            scope.launch {
                val buffer = ByteArray(2048)
                var consecutiveZeroReads = 0
                while (isActive && isListeningState && !isStopRequested) {
                    val bytesRead = recorder.read(buffer, 0, buffer.size)
                    if (bytesRead > 0) {
                        consecutiveZeroReads = 0
                        pcmOutputStream?.write(buffer, 0, bytesRead)
                        val rmsLevel = calculateRms(buffer, bytesRead)
                        callback.onAudioLevelChanged(rmsLevel)
                    } else if (bytesRead < 0) {
                        break
                    } else {
                        consecutiveZeroReads++
                        if (consecutiveZeroReads >= 50) {
                            break
                        }
                        delay(10L)
                    }
                }
            }
        }
    }

    override suspend fun stopListening() {
        withContext(ioDispatcher) {
            if (!isListeningState) return@withContext

            isStopRequested = true
            isListeningState = false

            val recorder = currentRecorder
            currentRecorder = null
            recorder?.stop()
            recorder?.release()

            sessionScope?.cancel()
            sessionScope = null

            val rawPcm = pcmOutputStream?.toByteArray() ?: ByteArray(0)
            pcmOutputStream = null
            val callback = activeCallback
            activeCallback = null

            if (rawPcm.isEmpty()) {
                callback?.onError(
                    SttError(
                        code = -2,
                        message = "No audio data recorded"
                    )
                )
                return@withContext
            }

            callback?.onPartialResult("Processing speech with Whisper...")

            val wavData = pcmToWav(rawPcm)
            val response = apiClient.transcribeAudio(
                endpointUrl = endpointUrl,
                apiKey = apiKey,
                language = activeLanguageCode,
                model = model,
                audioData = wavData
            )

            if (response.isSuccess) {
                callback?.onFinalResult(
                    SttResult(
                        text = response.text,
                        confidence = response.confidence,
                        alternates = emptyList()
                    )
                )
            } else {
                val error = when (response.errorCode) {
                    401, 403 -> SttError.ConfigurationError(
                        message = response.errorDetails ?: "Invalid or missing API key",
                        cause = response.exception
                    )
                    503, 504 -> SttError.ProviderUnavailable(
                        message = response.errorDetails ?: "Whisper service unavailable",
                        cause = response.exception
                    )
                    else -> SttError(
                        code = response.errorCode,
                        message = response.errorDetails ?: "Whisper API transcription failed",
                        cause = response.exception
                    )
                }
                callback?.onError(error)
            }
        }
    }

    override suspend fun cancelListening() {
        withContext(ioDispatcher) {
            cancelListeningInternal()
        }
    }

    private fun cancelListeningInternal() {
        isListeningState = false
        isStopRequested = false

        currentRecorder?.stop()
        currentRecorder?.release()
        currentRecorder = null

        sessionScope?.cancel()
        sessionScope = null

        pcmOutputStream = null
        activeCallback = null
        activeLanguageCode = null
    }
}
