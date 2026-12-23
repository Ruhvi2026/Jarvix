package com.example.jarvix.device.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordMatcherTest {

    @Test
    fun matches_acceptsJarvixAndJarvisVariants() {
        assertTrue(WakeWordMatcher.matches("JarviX"))
        assertTrue(WakeWordMatcher.matches("hey jarvis take a screenshot"))
        assertTrue(WakeWordMatcher.matches("ok jarvix open youtube"))
        assertTrue(WakeWordMatcher.matches("হ্যালো জারভিস"))
        assertTrue(WakeWordMatcher.matches("জারভিক্স"))
    }

    @Test
    fun matches_rejectsUnrelatedSpeech() {
        assertFalse(WakeWordMatcher.matches("hello world"))
        assertFalse(WakeWordMatcher.matches("open settings"))
        assertFalse(WakeWordMatcher.matches(""))
    }

    @Test
    fun extractTrailingCommand_keepsInstructionSpokenAfterWakeWord() {
        assertEquals(
            "open blinkit and search apple",
            WakeWordMatcher.extractTrailingCommand("hey jarvis, open blinkit and search apple")
        )
        assertEquals(
            "take a screenshot",
            WakeWordMatcher.extractTrailingCommand("JarviX take a screenshot")
        )
        assertEquals(
            "ইউটিউব খোলো",
            WakeWordMatcher.extractTrailingCommand("হ্যালো জারভিস, ইউটিউব খোলো")
        )
        assertEquals("", WakeWordMatcher.extractTrailingCommand("hey jarvis"))
    }
}
