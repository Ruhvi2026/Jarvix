package com.example.jarvix.di

import android.content.Context
import android.net.Uri
import com.example.jarvix.domain.provider.DebugLlmBridge
import com.example.jarvix.domain.provider.LlmProvider
import com.example.jarvix.domain.provider.LocalOnDeviceLlmProvider
import com.example.jarvix.domain.provider.ValidationProgressState
import kotlinx.coroutines.flow.Flow

private object DebugLlmBridgeImpl : DebugLlmBridge {
    override val isDebugModelSupported: Boolean = true

    override fun createLocalLlmProvider(context: Context?): LlmProvider = LocalOnDeviceLlmProvider(context)

    override fun closeLocalLlmProviders(providers: List<LlmProvider>) {
        providers.filterIsInstance<LocalOnDeviceLlmProvider>().forEach { it.close() }
    }

    override fun getCachedModelsSizeBytes(providers: List<LlmProvider>): Long {
        return providers.filterIsInstance<LocalOnDeviceLlmProvider>()
            .firstOrNull()
            ?.getCachedModelsSizeBytes() ?: 0L
    }

    override suspend fun clearLocalModelCache(providers: List<LlmProvider>): Long {
        return providers.filterIsInstance<LocalOnDeviceLlmProvider>()
            .firstOrNull()
            ?.clearLocalModelCache() ?: 0L
    }

    override fun validateModelFileWithProgress(
        context: Context,
        uri: Uri,
        stepDelayMs: Long
    ): Flow<ValidationProgressState> {
        return LocalOnDeviceLlmProvider.validateModelFileWithProgress(context, uri, stepDelayMs)
    }

    override fun formatByteSize(bytes: Long): String {
        return LocalOnDeviceLlmProvider.formatByteSize(bytes)
    }
}

object DebugLlmBridgeFactory {
    fun create(): DebugLlmBridge = DebugLlmBridgeImpl
}
