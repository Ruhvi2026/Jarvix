package com.example.jarvix.domain.provider

import android.content.Context
import com.example.jarvix.data.datastore.SystemMemoryDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

/**
 * Cloud Gateway implementation of [LlmProvider] with unified URL/auth helpers shared between
 * [generateResponseStream], [fetchModels], and [testResponse], safe host parsing (no substring spoofing),
 * errorStream inspection, non-SSE JSON fallback, and cancellation-aware disconnects.
 */
class CloudGatewayLlmProvider(
    @Volatile var endpointUrl: String = "https://api.openai.com/v1/chat/completions",
    @Volatile var apiKey: String? = null,
    @Volatile var modelName: String = "gpt-4o-mini",
    @Volatile var isEnabled: Boolean = true,
    @Volatile var timeoutMillis: Int = 15000,
    var context: Context? = null
) : LlmProvider {

    private val dataStore: SystemMemoryDataStore?
        get() = context?.let { SystemMemoryDataStore(it.applicationContext) }

    suspend fun syncWithDataStore() {
        val ds = dataStore ?: return
        try {
            ds.cloudApiUrlFlow.firstOrNull()?.takeIf { it.isNotBlank() }?.let { endpointUrl = it }
            ds.cloudApiKeyFlow.firstOrNull()?.takeIf { it.isNotBlank() }?.let { apiKey = it }
            ds.cloudModelNameFlow.firstOrNull()?.takeIf { it.isNotBlank() }?.let { modelName = it }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
        }
    }

    override fun getProviderId(): String = "cloud_gateway"

    override fun getProviderName(): String = "Cloud Gateway LLM Provider"

    override val isLocal: Boolean = false

    override suspend fun isAvailable(): Boolean {
        syncWithDataStore()
        if (!isEnabled || endpointUrl.isBlank()) return false
        val isLocalHost = isLoopbackUrl(endpointUrl)
        return isAllowedEndpointUrl(endpointUrl) && (isLocalHost || !apiKey.isNullOrBlank())
    }

    override suspend fun generateResponse(prompt: String, options: LlmOptions): String {
        val builder = StringBuilder()
        generateResponseStream(prompt, options).collect { chunk ->
            builder.append(chunk.text)
        }
        return builder.toString()
    }

    override suspend fun generateResponseStream(prompt: String, options: LlmOptions): Flow<LlmChunk> = flow {
        syncWithDataStore()
        val key = apiKey?.trim()
        val rawEndpoint = endpointUrl.trim()
        val targetUrl = normalizeChatUrl(rawEndpoint)

        if (!isAllowedEndpointUrl(targetUrl)) {
            throw IllegalArgumentException("Cloud endpoint must use HTTPS (or HTTP loopback for local testing).")
        }
        val isLocalHost = isLoopbackUrl(targetUrl)
        if (key.isNullOrBlank() && !isLocalHost) {
            throw IllegalStateException(
                "Cloud Gateway API key is not configured. Please add your API key in Settings or switch to Local mode."
            )
        }

        val targetModel = when {
            !options.modelName.isNullOrBlank() -> options.modelName.trim()
            else -> modelName.trim()
        }

        var connection: HttpURLConnection? = null
        val cancellationHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                try {
                    connection?.disconnect()
                } catch (_: Exception) {
                }
            }
        }
        try {
            val effectiveTimeout = options.timeoutMillis ?: timeoutMillis
            connection = openJsonPostConnection(targetUrl, key, effectiveTimeout)

            val requestJson = buildChatCompletionRequestJson(
                prompt = prompt,
                options = options,
                model = targetModel,
                stream = true
            )

            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(requestJson.toString())
                writer.flush()
            }

            val responseCode = connection.responseCode
            if (responseCode in 200..299) {
                val contentType = connection.contentType?.lowercase().orEmpty()
                if (contentType.contains("text/event-stream")) {
                    var emittedAny = false
                    var totalChars = 0
                    BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            val trimmed = line.trim()
                            if (trimmed.startsWith("data:")) {
                                val data = trimmed.removePrefix("data:").trim()
                                if (data == "[DONE]") {
                                    emit(LlmChunk(text = "", isLast = true))
                                    emittedAny = true
                                    break
                                }
                                try {
                                    val json = JSONObject(data)
                                    val choices = json.optJSONArray("choices")
                                    if (choices != null && choices.length() > 0) {
                                        val delta = choices.getJSONObject(0).optJSONObject("delta")
                                        val content = delta?.getNullableString("content")
                                            ?: delta?.getNullableString("reasoning")
                                            ?: delta?.getNullableString("reasoning_content")
                                            ?: ""
                                        if (content.isNotEmpty()) {
                                            totalChars += content.length
                                            if (totalChars > MAX_STREAM_CHARS) {
                                                emit(LlmChunk(text = "", isLast = true))
                                                emittedAny = true
                                                break
                                            }
                                            emit(LlmChunk(text = content, isLast = false))
                                            emittedAny = true
                                        }
                                    }
                                } catch (_: Exception) {
                                    // Non-JSON SSE keepalive/comment line
                                }
                            }
                        }
                    }
                    if (!emittedAny) {
                        emit(LlmChunk(text = "", isLast = true))
                    }
                } else {
                    // Non-SSE standard JSON completion response fallback
                    val responseStr = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use {
                        it.readText().take(MAX_STREAM_CHARS)
                    }
                    val content = extractNonStreamingContent(responseStr)
                    emit(LlmChunk(text = content, isLast = true))
                }
            } else {
                val errBody = connection.errorStream?.let { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText().take(400) }
                }.orEmpty()
                val detail = when (responseCode) {
                    401, 403 -> "Authentication failed (HTTP $responseCode). Check your API key in Settings."
                    429 -> "Rate limit reached (HTTP 429). Please retry later."
                    else -> "Cloud Gateway HTTP Error $responseCode${if (errBody.isNotBlank()) ": $errBody" else ""}"
                }
                throw IllegalStateException(detail)
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            cancellationHandle.dispose()
            connection?.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        private const val MAX_STREAM_CHARS = 64_000

        /**
         * Parses URL host strictly so `?ref=localhost` or `127.0.0.1.evil.com` can never spoof loopback.
         */
        fun isLoopbackUrl(rawUrl: String): Boolean {
            return try {
                val host = URL(rawUrl.trim()).host.lowercase()
                host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host == "::1"
            } catch (_: Exception) {
                false
            }
        }

        fun isAllowedEndpointUrl(rawUrl: String): Boolean {
            return try {
                val parsed = URL(rawUrl.trim())
                val scheme = parsed.protocol.lowercase()
                val host = parsed.host
                if (host.isBlank()) return false
                scheme == "https" || (scheme == "http" && isLoopbackUrl(rawUrl))
            } catch (_: Exception) {
                false
            }
        }

        fun normalizeChatUrl(endpointUrl: String): String {
            val cleanUrl = endpointUrl.trim().trimEnd('/')
            if (cleanUrl.isBlank()) return ""
            return if (cleanUrl.endsWith("/chat/completions")) {
                cleanUrl
            } else {
                "$cleanUrl/chat/completions"
            }
        }

        fun normalizeModelsUrl(endpointUrl: String): String {
            val cleanUrl = endpointUrl.trim().trimEnd('/')
            return when {
                cleanUrl.endsWith("/chat/completions") -> cleanUrl.removeSuffix("/chat/completions") + "/models"
                cleanUrl.endsWith("/v1/messages") -> cleanUrl.removeSuffix("/messages") + "/models"
                else -> "$cleanUrl/models"
            }
        }

        internal fun formatAuthorizationHeader(apiKey: String): String {
            val clean = apiKey.trim()
            return if (clean.startsWith("Bearer ", ignoreCase = true)) clean else "Bearer $clean"
        }

        /**
         * Builds an OpenAI-compatible chat completion JSON payload, automatically promoting
         * the user message to multimodal `content` parts when [LlmOptions.images] is non-empty.
         */
        internal fun buildChatCompletionRequestJson(
            prompt: String,
            options: LlmOptions,
            model: String,
            stream: Boolean = true
        ): JSONObject {
            return JSONObject().apply {
                put("model", model)
                put("stream", stream)
                put("temperature", options.temperature)
                options.maxTokens?.let { put("max_tokens", it) }

                val messagesArray = JSONArray()
                if (!options.systemInstruction.isNullOrBlank()) {
                    messagesArray.put(JSONObject().apply {
                        put("role", "system")
                        put("content", options.systemInstruction)
                    })
                }
                messagesArray.put(JSONObject().apply {
                    put("role", "user")
                    if (options.images.isEmpty()) {
                        put("content", prompt)
                    } else {
                        val contentParts = JSONArray()
                        contentParts.put(JSONObject().apply {
                            put("type", "text")
                            put("text", prompt)
                        })
                        options.images.forEach { image ->
                            contentParts.put(JSONObject().apply {
                                put("type", "image_url")
                                put("image_url", JSONObject().apply {
                                    put("url", "data:${image.mimeType};base64,${image.base64Data}")
                                    put("detail", image.detail)
                                })
                            })
                        }
                        put("content", contentParts)
                    }
                })
                put("messages", messagesArray)
            }
        }

        private fun openJsonPostConnection(targetUrl: String, apiKey: String?, timeoutMillis: Int): HttpURLConnection {
            return (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMillis
                readTimeout = timeoutMillis
                instanceFollowRedirects = false
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (!apiKey.isNullOrBlank()) {
                    setRequestProperty("Authorization", formatAuthorizationHeader(apiKey))
                }
            }
        }

        private fun JSONObject.getNullableString(key: String): String? {
            if (this.isNull(key)) return null
            val str = this.optString(key, "")
            return if (str.equals("null", ignoreCase = true) || str.isBlank()) null else str
        }

        private fun extractNonStreamingContent(responseStr: String): String {
            return try {
                val json = JSONObject(responseStr)
                val choices = json.optJSONArray("choices")
                if (choices != null && choices.length() > 0) {
                    val choice0 = choices.optJSONObject(0)
                    val message = choice0?.optJSONObject("message")
                    val content = message?.getNullableString("content")
                        ?: message?.getNullableString("reasoning")
                        ?: message?.getNullableString("reasoning_content")
                        ?: choice0?.getNullableString("text")
                    content.orEmpty()
                } else {
                    ""
                }
            } catch (_: Exception) {
                ""
            }
        }

        suspend fun fetchModels(endpointUrl: String, apiKey: String, timeoutMillis: Int = 15000): List<String> =
            withContext(Dispatchers.IO) {
                var connection: HttpURLConnection? = null
                try {
                    val cleanUrl = endpointUrl.trim()
                    val cleanKey = apiKey.trim()
                    if (cleanUrl.isBlank() || !isAllowedEndpointUrl(cleanUrl)) return@withContext emptyList()

                    val modelsUrlStr = normalizeModelsUrl(cleanUrl)
                    connection = (URL(modelsUrlStr).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = timeoutMillis
                        readTimeout = timeoutMillis
                        instanceFollowRedirects = false
                        setRequestProperty("Accept", "application/json")
                        if (cleanKey.isNotBlank()) {
                            setRequestProperty("Authorization", formatAuthorizationHeader(cleanKey))
                        }
                    }

                    val responseCode = connection.responseCode
                    if (responseCode in 200..299) {
                        val responseStr = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
                        val json = JSONObject(responseStr)
                        val dataArray = json.optJSONArray("data")
                        val models = mutableListOf<String>()
                        if (dataArray != null) {
                            for (i in 0 until dataArray.length()) {
                                val id = dataArray.optJSONObject(i)?.optString("id")
                                if (!id.isNullOrBlank()) models.add(id)
                            }
                        }
                        models.sorted()
                    } else {
                        connection.errorStream?.close()
                        emptyList()
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    emptyList()
                } finally {
                    connection?.disconnect()
                }
            }

        suspend fun testResponse(
            endpointUrl: String,
            apiKey: String,
            modelName: String,
            timeoutMillis: Int = 15000
        ): Result<String> = withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                val cleanModel = modelName.trim()
                if (cleanModel.isBlank()) {
                    return@withContext Result.failure(IllegalArgumentException("Please select a model from the list first."))
                }
                val cleanUrl = endpointUrl.trim()
                if (cleanUrl.isBlank() || !isAllowedEndpointUrl(cleanUrl)) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Endpoint must be a valid HTTPS URL (or HTTP loopback for local testing).")
                    )
                }

                val chatUrlStr = normalizeChatUrl(cleanUrl)
                connection = openJsonPostConnection(chatUrlStr, apiKey, timeoutMillis)

                val requestJson = JSONObject().apply {
                    put("model", cleanModel)
                    put("max_tokens", 16)
                    put("messages", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("content", "Hello")
                    }))
                }

                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(requestJson.toString())
                    writer.flush()
                }

                val responseCode = connection.responseCode
                if (responseCode in 200..299) {
                    val responseStr = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
                    val content = extractNonStreamingContent(responseStr).ifBlank { "OK (HTTP $responseCode)" }
                    Result.success(content)
                } else {
                    val err = connection.errorStream?.let { s ->
                        BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { it.readText().take(240) }
                    }.orEmpty()
                    Result.failure(IllegalStateException("HTTP $responseCode${if (err.isNotBlank()) ": $err" else ""}"))
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Result.failure(e)
            } finally {
                connection?.disconnect()
            }
        }
    }
}
