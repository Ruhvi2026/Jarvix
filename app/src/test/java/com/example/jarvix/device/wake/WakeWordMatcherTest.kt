package com.example.jarvix.device.wake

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
}
