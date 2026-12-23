package com.example.jarvix.domain.intent

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCommandNormalizerTest {

    @Test
    fun normalizeForCommand_mergesCommonSplitSttWords() {
        assertEquals("take a screenshot", VoiceCommandNormalizer.normalizeForCommand("take a screen shot"))
        assertEquals("open blinkit and search apple", VoiceCommandNormalizer.normalizeForCommand("open blink it and search apple"))
        assertEquals("open youtube and play a song", VoiceCommandNormalizer.normalizeForCommand("open you tube and play a song"))
        assertEquals("call baba on whatsapp", VoiceCommandNormalizer.normalizeForCommand("call baba on whats app"))
        assertEquals("search on chatgpt", VoiceCommandNormalizer.normalizeForCommand("search on chat gpt"))
        assertEquals("turn on flashlight", VoiceCommandNormalizer.normalizeForCommand("turn on flash light"))
        assertEquals("open wifi settings", VoiceCommandNormalizer.normalizeForCommand("open wi fi settings"))
    }

    @Test
    fun normalizeForCommand_preservesBengaliAndRegularQueries() {
        assertEquals("বাবাকে কল করো", VoiceCommandNormalizer.normalizeForCommand("  বাবাকে   কল করো  "))
        assertEquals("search Nehru birthday", VoiceCommandNormalizer.normalizeForCommand("search Nehru birthday"))
    }
}
