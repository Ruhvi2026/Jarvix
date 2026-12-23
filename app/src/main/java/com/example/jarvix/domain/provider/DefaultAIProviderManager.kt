package com.example.jarvix.domain.provider

import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * Default in-memory implementation of [AIProviderManager] using explicit capability flags
 * (`isLocal` / `isOfflineCapable`), safe CancellationException propagation, and saved active IDs
 * across Force Offline toggles.
 */
class DefaultAIProviderManager : AIProviderManager {

    private val sttProviders = ConcurrentHashMap<String, SttProvider>()
    private val llmProviders = ConcurrentHashMap<String, LlmProvider>()

    @Volatile
    private var activeSttId: String? = null

    @Volatile
    private var activeLlmId: String? = null

    @Volatile
    private var previousOnlineSttId: String? = null

    @Volatile
    private var previousOnlineLlmId: String? = null

    @Volatile
    private var forceOffline: Boolean = false

    override fun setForceOffline(enabled: Boolean) {
        if (enabled && !forceOffline) {
            previousOnlineSttId = activeSttId
            previousOnlineLlmId = activeLlmId
            forceOffline = true

            val localLlm = llmProviders["local_on_device"]
                ?: llmProviders.values.firstOrNull { it.isLocal || it is LocalOnDeviceLlmProvider }
            if (localLlm != null) activeLlmId = localLlm.getProviderId()

            val offlineStt = sttProviders["android_native_stt"]
                ?: sttProviders["system_native"]
                ?: sttProviders.values.firstOrNull { it.isOfflineCapable }
            if (offlineStt != null) activeSttId = offlineStt.getProviderId()
        } else if (!enabled && forceOffline) {
            forceOffline = false
            previousOnlineLlmId?.takeIf { llmProviders.containsKey(it) }?.let { activeLlmId = it }
            previousOnlineSttId?.takeIf { sttProviders.containsKey(it) }?.let { activeSttId = it }
        } else {
            forceOffline = enabled
        }
    }

    override fun isForceOffline(): Boolean = forceOffline

    override fun registerSttProvider(provider: SttProvider) {
        sttProviders[provider.getProviderId()] = provider
        if (activeSttId == null) {
            activeSttId = provider.getProviderId()
        }
    }

    override fun registerLlmProvider(provider: LlmProvider) {
        llmProviders[provider.getProviderId()] = provider
        if (activeLlmId == null) {
            activeLlmId = provider.getProviderId()
        }
    }

    override fun unregisterSttProvider(providerId: String) {
        sttProviders.remove(providerId)
        if (activeSttId == providerId) {
            activeSttId = sttProviders.keys.firstOrNull()
        }
    }

    override fun unregisterLlmProvider(providerId: String) {
        llmProviders.remove(providerId)
        if (activeLlmId == providerId) {
            activeLlmId = llmProviders.keys.firstOrNull()
        }
    }

    override fun getSttProviders(): List<SttProvider> = sttProviders.values.toList()

    override fun getLlmProviders(): List<LlmProvider> = llmProviders.values.toList()

    override fun getActiveSttProvider(): SttProvider? {
        if (forceOffline) {
            val offlineProvider = sttProviders["android_native_stt"]
                ?: sttProviders["system_native"]
                ?: sttProviders.values.firstOrNull { it.isOfflineCapable }
            if (offlineProvider != null) return offlineProvider
            return null
        }
        return activeSttId?.let { sttProviders[it] }
    }

    override fun getActiveLlmProvider(): LlmProvider? {
        if (forceOffline) {
            return llmProviders["local_on_device"]
                ?: llmProviders.values.firstOrNull { it.isLocal || it is LocalOnDeviceLlmProvider }
        }
        return activeLlmId?.let { llmProviders[it] }
    }

    override fun setActiveSttProvider(providerId: String): Boolean {
        return if (sttProviders.containsKey(providerId)) {
            activeSttId = providerId
            if (!forceOffline) previousOnlineSttId = providerId
            true
        } else {
            false
        }
    }

    override fun setActiveLlmProvider(providerId: String): Boolean {
        return if (llmProviders.containsKey(providerId)) {
            activeLlmId = providerId
            if (!forceOffline) previousOnlineLlmId = providerId
            true
        } else {
            false
        }
    }

    private suspend fun safeIsAvailable(provider: LlmProvider): Boolean {
        return try {
            provider.isAvailable()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            false
        }
    }

    private suspend fun safeIsAvailable(provider: SttProvider): Boolean {
        return try {
            provider.isAvailable()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            false
        }
    }

    override suspend fun selectBestAvailableLlmProvider(): LlmProvider? {
        if (forceOffline) {
            val localProvider = llmProviders["local_on_device"]
                ?: llmProviders.values.firstOrNull { it.isLocal || it is LocalOnDeviceLlmProvider }
            if (localProvider != null && safeIsAvailable(localProvider)) {
                activeLlmId = localProvider.getProviderId()
                return localProvider
            }
            return null
        }

        // 1. Honor user's active selection if available
        activeLlmId?.let { llmProviders[it] }?.let { active ->
            if (safeIsAvailable(active)) return active
        }

        // 2. Cloud Gateway next
        val cloudProvider = llmProviders["cloud_gateway"]
            ?: llmProviders.values.firstOrNull { !it.isLocal }
        if (cloudProvider != null && safeIsAvailable(cloudProvider)) {
            activeLlmId = cloudProvider.getProviderId()
            return cloudProvider
        }

        // 3. Local On-Device fallback
        val localProvider = llmProviders["local_on_device"]
            ?: llmProviders.values.firstOrNull { it.isLocal || it is LocalOnDeviceLlmProvider }
        if (localProvider != null && safeIsAvailable(localProvider)) {
            activeLlmId = localProvider.getProviderId()
            return localProvider
        }

        return null
    }

    override suspend fun getHealthStatus(): Map<String, ProviderHealth> {
        val healthMap = mutableMapOf<String, ProviderHealth>()

        for ((id, provider) in sttProviders) {
            val isOfflineSafe = provider.isOfflineCapable
            val available = if (forceOffline && !isOfflineSafe) false else safeIsAvailable(provider)
            val status = when {
                forceOffline && !isOfflineSafe -> "Offline (Force Offline)"
                available -> "Ready"
                else -> "Unavailable"
            }
            healthMap[id] = ProviderHealth(
                providerId = id,
                providerName = provider.getProviderName(),
                providerType = ProviderType.STT,
                isAvailable = available,
                statusMessage = status
            )
        }

        for ((id, provider) in llmProviders) {
            val isOfflineSafe = provider.isLocal
            val available = if (forceOffline && !isOfflineSafe) false else safeIsAvailable(provider)
            val status = when {
                forceOffline && !isOfflineSafe -> "Offline (Force Offline)"
                available -> "Ready"
                else -> "Unavailable"
            }
            healthMap[id] = ProviderHealth(
                providerId = id,
                providerName = provider.getProviderName(),
                providerType = ProviderType.LLM,
                isAvailable = available,
                statusMessage = status
            )
        }

        return healthMap
    }
}
