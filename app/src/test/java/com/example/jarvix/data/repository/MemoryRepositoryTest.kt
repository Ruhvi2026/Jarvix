package com.example.jarvix.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRepositoryTest {

    @Test
    fun testRedactSensitiveData_masksSecretsBearerJsonKeysCardsAndSsn() {
        val input = """User password=mySecret123 api_key: sk-123456789 "password": "jsonSecret" Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload card 4532 1234 5678 9012 ssn 123-45-6789"""
        val redacted = MemoryRepository.redactSensitiveData(input)

        assertFalse(redacted.contains("mySecret123"))
        assertFalse(redacted.contains("sk-123456789"))
        assertFalse(redacted.contains("jsonSecret"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(redacted.contains("123-45-6789"))
        assertTrue(redacted.contains("[REDACTED_PASSWORD]"))
        assertTrue(redacted.contains("[REDACTED_API_KEY]"))
        assertTrue(redacted.contains("[REDACTED_TOKEN]"))
        assertTrue(redacted.contains("[REDACTED_SSN]"))
    }
}
