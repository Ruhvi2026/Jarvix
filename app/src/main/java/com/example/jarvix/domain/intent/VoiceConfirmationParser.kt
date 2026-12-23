package com.example.jarvix.domain.intent

import java.util.Locale

sealed interface VoiceConfirmationReply {
    data object Confirm : VoiceConfirmationReply
    data object Cancel : VoiceConfirmationReply
    data class SelectIndex(val zeroBasedIndex: Int) : VoiceConfirmationReply
    data object Unrecognized : VoiceConfirmationReply
}

/**
 * Parses short spoken or typed replies during voice-driven call confirmation or
 * multi-contact disambiguation (supports English, Banglish, and Bengali).
 */
object VoiceConfirmationParser {

    private val AFFIRMATIVE_EXACT = setOf(
        "ok", "okay", "yes", "yeah", "yep", "yup", "sure", "confirm", "approved", "approve",
        "call", "dial", "proceed", "go ahead", "do it", "haan", "han", "ha", "haa", "ji",
        "হ্যাঁ", "হাঁ", "জি", "ঠিক আছে", "করো", "কল করো", "হয়েছে", "আচ্ছা", "হুম"
    )

    private val NEGATIVE_EXACT = setOf(
        "no", "nope", "nah", "cancel", "stop", "abort", "reject", "never mind", "nevermind",
        "don't call", "do not call", "na", "naa", "thak", "bad dao",
        "না", "থাক", "করো না", "কল করো না", "বাদ দাও", "দরকার নেই", "বন্ধ করো"
    )

    private val INDEX_WORDS: Map<String, Int> = mapOf(
        "1" to 0, "one" to 0, "first" to 0, "1st" to 0, "ek" to 0, "prothom" to 0, "প্রথম" to 0, "এক" to 0, "১" to 0,
        "2" to 1, "two" to 1, "second" to 1, "2nd" to 1, "dui" to 1, "ditiyo" to 1, "দ্বিতীয়" to 1, "দ্বিতীয়" to 1, "দুই" to 1, "২" to 1,
        "3" to 2, "three" to 2, "third" to 2, "3rd" to 2, "tin" to 2, "tritiyo" to 2, "তৃতীয়" to 2, "তৃতীয়" to 2, "তিন" to 2, "৩" to 2,
        "4" to 3, "four" to 3, "fourth" to 3, "4th" to 3, "char" to 3, "চার" to 3, "৪" to 3
    )

    fun parse(rawInput: String): VoiceConfirmationReply {
        val cleaned = rawInput.lowercase(Locale.ROOT)
            .trim()
            .trimEnd('.', '!', '?', '।')
            .replace(Regex("""\s+"""), " ")
        if (cleaned.isEmpty()) return VoiceConfirmationReply.Unrecognized

        // Check negative before affirmative to avoid "no, wait" -> false positive
        if (cleaned in NEGATIVE_EXACT || cleaned.startsWith("no ") || cleaned.startsWith("cancel")) {
            return VoiceConfirmationReply.Cancel
        }

        // Direct numeric / ordinal selection (e.g. "2", "second", "number 2", "option 1")
        INDEX_WORDS[cleaned]?.let { return VoiceConfirmationReply.SelectIndex(it) }
        val optionRegex = Regex("""(?:option|number|no\.?|pick|select|choose)?\s*([1-4]|১|২|৩|৪|one|two|three|four|first|second|third|fourth|prothom|ditiyo|প্রথম|দ্বিতীয়|দ্বিতীয়|তৃতীয়|তৃতীয়)""")
        val tokens = cleaned.split(" ")
        if (tokens.size <= 3) {
            for (tok in tokens) {
                INDEX_WORDS[tok]?.let { return VoiceConfirmationReply.SelectIndex(it) }
            }
            optionRegex.matchEntire(cleaned)?.groupValues?.get(1)?.let { key ->
                INDEX_WORDS[key]?.let { return VoiceConfirmationReply.SelectIndex(it) }
            }
        }

        if (cleaned in AFFIRMATIVE_EXACT ||
            cleaned.startsWith("yes ") ||
            cleaned.startsWith("ok ") ||
            cleaned.startsWith("okay ") ||
            cleaned.startsWith("haan ") ||
            cleaned.startsWith("হ্যাঁ ")
        ) {
            return VoiceConfirmationReply.Confirm
        }

        return VoiceConfirmationReply.Unrecognized
    }

    /**
     * Formats a phone number into a concise, privacy-friendly spoken hint with initial + last digits
     * (e.g. "+919876543210" -> "starting 98, ending 3210").
     */
    fun formatSpokenNumberHint(phoneNumber: String): String {
        val digits = phoneNumber.filter { it.isDigit() }
        val localDigits = if (digits.length > 10) digits.takeLast(10) else digits
        return when {
            localDigits.length >= 6 -> {
                val head = localDigits.take(2)
                val tail = localDigits.takeLast(4)
                "starting $head, ending $tail"
            }
            localDigits.isNotEmpty() -> "ending ${localDigits.takeLast(4)}"
            else -> phoneNumber
        }
    }
}
