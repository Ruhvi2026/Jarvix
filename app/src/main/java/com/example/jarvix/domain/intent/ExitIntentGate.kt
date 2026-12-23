package com.example.jarvix.domain.intent

import java.util.Locale

/**
 * Local, zero-latency classifier that checks if user input is an explicit exit/stop command
 * across English, Bengali, and Banglish without triggering false positives on task commands
 * such as "stop music", "cancel alarm", or "stop by the store".
 */
object ExitIntentGate {

    private val EXIT_PHRASES: Set<String> = setOf(
        // English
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

        // Bengali
        "থামো",
        "থাম",
        "বন্ধ করো",
        "বন্ধ কর",
        "চুপ করো",
        "চুপ",
        "বাদ দাও",
        "থাক",
        "বলা বন্ধ করো",

        // Banglish
        "thamo",
        "bondho koro",
        "bad dao",
        "chup koro"
    )

    private val WAKE_WORD_PREFIXES: List<String> = listOf(
        "hey jarvis",
        "hey jarvix",
        "jarvis",
        "jarvix",
        "জারভিস",
        "জারভিক্স"
    )

    /**
     * Returns true ONLY if input represents a standalone exit command.
     */
    fun isExitCommand(input: String): Boolean {
        var text = input.trim().lowercase(Locale.ROOT)
        if (text.isEmpty()) return false

        // Strip trailing punctuation
        text = stripTrailingPunctuation(text)
        if (text.isEmpty()) return false

        // Strip optional wake word prefix if present
        for (prefix in WAKE_WORD_PREFIXES) {
            if (text.startsWith(prefix)) {
                val remainder = text.substring(prefix.length).trim()
                val cleanedRemainder = stripLeadingPunctuation(remainder)
                if (cleanedRemainder.isNotEmpty()) {
                    text = cleanedRemainder
                }
                break
            }
        }

        text = stripTrailingPunctuation(text)
        return text in EXIT_PHRASES
    }

    private fun stripTrailingPunctuation(input: String): String {
        var s = input
        while (s.isNotEmpty() && (s.endsWith(".") || s.endsWith("!") || s.endsWith("?") || s.endsWith("।") || s.endsWith(",") || s.endsWith(";"))) {
            s = s.dropLast(1).trim()
        }
        return s
    }

    private fun stripLeadingPunctuation(input: String): String {
        var s = input
        while (s.isNotEmpty() && (s.startsWith(",") || s.startsWith(":") || s.startsWith("-") || s.startsWith(";"))) {
            s = s.drop(1).trim()
        }
        return s
    }
}
