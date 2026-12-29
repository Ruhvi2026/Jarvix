package com.example.jarvix.domain.provider

import com.example.jarvix.data.remote.AuthSessionStore
import com.example.jarvix.data.remote.JarvisApiClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Production cloud LLM provider that routes every AI request exclusively through the
 * owner-managed Jarvis Cloudflare Worker API Gateway.
 * Contains ZERO provider API keys and NEVER falls back to a local LLM silently.
 */
class JarvisCloudLlmProvider(
    private val apiClient: JarvisApiClient,
    private val sessionStore: AuthSessionStore,
    private val consentGrantedProvider: suspend () -> Boolean = { true }
) : LlmProvider {

    override fun getProviderId(): String = "jarvis_cloud"

    override fun getProviderName(): String = "Jarvis Cloud AI"

    override val isLocal: Boolean = false

    override suspend fun isAvailable(): Boolean {
        return sessionStore.getSession() != null
    }

    override suspend fun generateResponse(prompt: String, options: LlmOptions): String {
        if (!consentGrantedProvider()) {
            throw IllegalStateException("Please accept the Jarvis cloud privacy notice before sending requests.")
        }
        val images = JSONArray()
        options.images.forEach { img ->
            images.put(
                JSONObject()
                    .put("mime_type", img.mimeType)
                    .put("base64_data", img.base64Data)
                    .put("detail", img.detail)
            )
        }
        val feature = if (options.images.isNotEmpty()) "vision_step" else "chat"
        return apiClient.generateAi(
            prompt = prompt,
            feature = feature,
            systemInstruction = options.systemInstruction,
            maxOutputTokens = options.maxTokens ?: 512,
            temperature = options.temperature,
            images = images
        )
    }

    override suspend fun generateResponseStream(prompt: String, options: LlmOptions): Flow<LlmChunk> = flow {
        val text = generateResponse(prompt, options)
        emit(LlmChunk(text = text, isLast = true))
    }
}
