package com.example.jarvix.domain.intent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitIntentGateTest {

    @Test
    fun isExitCommand_returnsTrueForEnglishPositivePhrases() {
        val englishPhrases = listOf(
            "stop",
            "cancel",
            "quiet",
            "silence",
            "mute",
            "never mind",
            "nevermind",
            "exit",
            "abort",
            "stop it",
            "stop talking",
            "STOP!",
            "Cancel.",
            "never mind?"
        )
        for (phrase in englishPhrases) {
            assertTrue("Expected '$phrase' to be recognized as exit command", ExitIntentGate.isExitCommand(phrase))
        }
    }

    @Test
    fun isExitCommand_returnsTrueForBengaliPositivePhrases() {
        val bengaliPhrases = listOf(
            "থামো",
            "থাম",
            "বন্ধ করো",
            "বন্ধ কর",
            "চুপ করো",
            "চুপ",
            "বাদ দাও",
            "থাক",
            "বলা বন্ধ করো",
            "থামো।",
            "বন্ধ করো!",
            "চুপ?"
        )
        for (phrase in bengaliPhrases) {
            assertTrue("Expected '$phrase' to be recognized as exit command", ExitIntentGate.isExitCommand(phrase))
        }
    }

    @Test
    fun isExitCommand_returnsTrueForBanglishPositivePhrases() {
        val banglishPhrases = listOf(
            "thamo",
            "bondho koro",
            "bad dao",
            "chup koro",
            "thamo!",
            "bondho koro."
        )
        for (phrase in banglishPhrases) {
            assertTrue("Expected '$phrase' to be recognized as exit command", ExitIntentGate.isExitCommand(phrase))
        }
    }

    @Test
    fun isExitCommand_handlesWakeWordPrefixes() {
        val prefixedPhrases = listOf(
            "jarvis stop",
            "hey jarvix, cancel!",
            "জারভিস থামো।",
            "hey jarvis stop it",
            "JARVIX: QUIET",
            "জারভিক্স বন্ধ করো"
        )
        for (phrase in prefixedPhrases) {
            assertTrue("Expected '$phrase' to be recognized as exit command", ExitIntentGate.isExitCommand(phrase))
        }
    }

    @Test
    fun isExitCommand_returnsFalseForFalsePositiveNegatives() {
        val falsePositives = listOf(
            "stop music in Spotify",
            "stop timer",
            "cancel alarm",
            "stop by the store",
            "open nevermind album",
            "never mind going to the park",
            "bad dao project file",
            "quiet mode on",
            "exit standard mode",
            "jarvis open spotify",
            "jarvis",
            "hey jarvix"
        )
        for (phrase in falsePositives) {
            assertFalse("Expected '$phrase' NOT to be recognized as standalone exit command", ExitIntentGate.isExitCommand(phrase))
        }
    }
}
