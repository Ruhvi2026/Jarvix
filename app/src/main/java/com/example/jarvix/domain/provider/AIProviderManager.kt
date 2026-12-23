package com.example.jarvix.domain.provider

/**
 * Categorization enum for supported AI provider types.
 */
enum class ProviderType {
    STT,
    LLM
}

/**
 * Health and operational status metadata for registered AI providers.
 */
data class ProviderHealth(
    val providerId: String,
    val providerName: String,
    val providerType: ProviderType,
    val isAvailable: Boolean,
    val statusMessage: String = "OK"
)

/**
 * Contract for managing registered speech and language AI providers.
 */
interface AIProviderManager {
    fun registerSttProvider(provider: SttProvider)
    fun registerLlmProvider(provider: LlmProvider)
    fun unregisterSttProvider(providerId: String)
    fun unregisterLlmProvider(providerId: String)

    fun getSttProviders(): List<SttProvider>
    fun getLlmProviders(): List<LlmProvider>

    fun getActiveSttProvider(): SttProvider?
    fun getActiveLlmProvider(): LlmProvider?

    fun setActiveSttProvider(providerId: String): Boolean
    fun setActiveLlmProvider(providerId: String): Boolean

    /**
     * Toggles force offline mode. When enabled, routes STT to local/native providers
     * and LLM to LocalOnDeviceLlmProvider.
     */
    fun setForceOffline(enabled: Boolean)

    /**
     * Returns true if force offline mode is currently active.
     */
    fun isForceOffline(): Boolean

    /**
     * Performs automatic failover to select and return the highest priority available LLM provider.
     */
    suspend fun selectBestAvailableLlmProvider(): LlmProvider? = getActiveLlmProvider()

    suspend fun getHealthStatus(): Map<String, ProviderHealth>
}
