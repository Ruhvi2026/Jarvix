package com.example.jarvix.domain.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudGatewayLlmProviderTest {

    @Test
    fun isLoopbackUrl_preventsSubstringSpoofing() {
        assertTrue(CloudGatewayLlmProvider.isLoopbackUrl("http://localhost:11434/v1"))
        assertTrue(CloudGatewayLlmProvider.isLoopbackUrl("http://127.0.0.1:8080/v1/chat/completions"))
        assertTrue(CloudGatewayLlmProvider.isLoopbackUrl("http://10.0.2.2:11434/v1"))

        assertFalse(CloudGatewayLlmProvider.isLoopbackUrl("https://evil.example/?ref=localhost"))
        assertFalse(CloudGatewayLlmProvider.isLoopbackUrl("http://127.0.0.1.evil.example/v1"))
    }

    @Test
    fun isAllowedEndpointUrl_enforcesHttpsExceptLoopback() {
        assertTrue(CloudGatewayLlmProvider.isAllowedEndpointUrl("https://api.openai.com/v1/chat/completions"))
        assertTrue(CloudGatewayLlmProvider.isAllowedEndpointUrl("http://localhost:11434/v1/chat/completions"))
        assertFalse(CloudGatewayLlmProvider.isAllowedEndpointUrl("http://api.openai.com/v1/chat/completions"))
        assertFalse(CloudGatewayLlmProvider.isAllowedEndpointUrl("file:///etc/passwd"))
    }

    @Test
    fun normalizeUrls_andAuthHeader_handleEdgeCases() {
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            CloudGatewayLlmProvider.normalizeChatUrl("https://api.example.com/v1/")
        )
        assertEquals(
            "https://api.example.com/chat/completions/v1/models",
            CloudGatewayLlmProvider.normalizeModelsUrl("https://api.example.com/chat/completions/v1/chat/completions")
        )
        assertEquals("Bearer sk-abc", CloudGatewayLlmProvider.formatAuthorizationHeader("sk-abc"))
        assertEquals("Bearer sk-abc", CloudGatewayLlmProvider.formatAuthorizationHeader("Bearer sk-abc"))
    }
}
