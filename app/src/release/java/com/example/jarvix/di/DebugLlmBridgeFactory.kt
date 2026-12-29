package com.example.jarvix.di

import com.example.jarvix.domain.provider.DebugLlmBridge
import com.example.jarvix.domain.provider.NoOpDebugLlmBridge

object DebugLlmBridgeFactory {
    fun create(): DebugLlmBridge = NoOpDebugLlmBridge
}
