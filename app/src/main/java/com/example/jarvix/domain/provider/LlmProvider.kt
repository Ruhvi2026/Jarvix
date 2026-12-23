package com.example.jarvix.domain.provider

import kotlinx.coroutines.flow.Flow

/**
 * Data model representing a single chunk in a streaming LLM response.
 */
data class LlmChunk(
    val text: String,
    val isLast: Boolean = false,
    val metadata: Map<String, String> = emptyMap()
)

/**
 * Configuration options for LLM text generation requests.
 */
data class LlmOptions(
    val temperature: Float = 0.7f,
    val maxTokens: Int? = null,
    val systemInstruction: String? = null,
    val stopSequences: List<String> = emptyList(),
    val modelName: String? = null
)

/**
 * Domain contract for Large Language Model (LLM) providers.
 */
interface LlmProvider {
    fun getProviderId(): String
    fun getProviderName(): String

    /**
     * True if inference stays entirely on-device (safe for Force Offline mode).
     */
    val isLocal: Boolean get() = false

    suspend fun isAvailable(): Boolean
    suspend fun generateResponse(prompt: String, options: LlmOptions = LlmOptions()): String
    suspend fun generateResponseStream(prompt: String, options: LlmOptions = LlmOptions()): Flow<LlmChunk>
}
