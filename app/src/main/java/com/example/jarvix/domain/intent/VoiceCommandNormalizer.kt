package com.example.jarvix.domain.intent

import java.util.Locale

/**
 * Normalizes noisy speech-to-text transcripts (split compound words, stray punctuation,
 * filler spacing) so voice commands like "take a screen shot" or "open blink it and search apple"
 * match deterministically just like typed commands.
 */
object VoiceCommandNormalizer {

    private val SPLIT_COMPOUND_REPLACEMENTS: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)\bscreen\s+shot\b""") to "screenshot",
        Regex("""(?i)\bscreen\s+shots\b""") to "screenshot",
        Regex("""(?i)\byou\s+tube\b""") to "youtube",
        Regex("""(?i)\bwhats?\s*['’]?\s*app\b""") to "whatsapp",
        Regex("""(?i)\bchat\s+g\s*p\s*t\b""") to "chatgpt",
        Regex("""(?i)\bchat\s+gpt\b""") to "chatgpt",
        Regex("""(?i)\bblink\s+it\b""") to "blinkit",
        Regex("""(?i)\bface\s+book\b""") to "facebook",
        Regex("""(?i)\binsta\s+gram\b""") to "instagram",
        Regex("""(?i)\btele\s+gram\b""") to "telegram",
        Regex("""(?i)\bg\s+mail\b""") to "gmail",
        Regex("""(?i)\bflip\s+kart\b""") to "flipkart",
        Regex("""(?i)\bsnap\s+chat\b""") to "snapchat",
        Regex("""(?i)\bflash\s+light\b""") to "flashlight",
        Regex("""(?i)\bwi\s*[-]?\s*fi\b""") to "wifi",
        Regex("""(?i)\bblue\s+tooth\b""") to "bluetooth",
        Regex("""(?i)\bplay\s+store\b""") to "play store",
        Regex("""(?i)\bphone\s+pay\b""") to "phonepe",
        Regex("""(?i)\bphone\s+pe\b""") to "phonepe",
        Regex("""(?i)\bpay\s+tm\b""") to "paytm",
        Regex("""(?i)\bg\s+pay\b""") to "gpay",
        Regex("""(?i)\bgoogle\s+pay\b""") to "gpay",
        Regex("""(?i)\bzo\s+mato\b""") to "zomato",
        Regex("""(?i)\bswig\s+gy\b""") to "swiggy",
        Regex("""(?i)\bvideo\s+cal\b""") to "video call",
        Regex("""(?i)\bwhat\s+app\b""") to "whatsapp"
    )

    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    /**
     * Normalizes whitespace and merges common STT-split app & action words while keeping
     * Bengali text and general search terms intact.
     */
    fun normalizeForCommand(input: String): String {
        var result = input.trim().replace(MULTI_SPACE_REGEX, " ")
        if (result.isEmpty()) return result
        for ((regex, replacement) in SPLIT_COMPOUND_REPLACEMENTS) {
            result = regex.replace(result, replacement)
        }
        return result.replace(MULTI_SPACE_REGEX, " ").trim()
    }

    /**
     * Lowercase normalized form used inside classifiers and matchers.
     */
    fun normalizeLower(input: String): String =
        normalizeForCommand(input).lowercase(Locale.ROOT)
}
