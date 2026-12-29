package com.example.jarvix.domain.intent

import com.example.jarvix.domain.tools.LocalWeatherHelper
import java.util.Locale

interface IntentClassifier {
    suspend fun classify(userInput: String): UserIntent
}

object NegationDetector {
    private val NEGATION_PREFIXES = listOf("don't ", "dont ", "do not ", "never ", "stop ", "cancel ")
    private val NEGATION_PHRASES = listOf(
        "don't go", "do not go", "don't tap", "do not tap",
        "don't open", "do not open", "don't click", "do not click",
        "don't delete", "do not delete", "don't send", "do not send",
        "don't call", "do not call",
        "করো না", "খুলো না", "খুলবেন না", "যেও না", "বন্ধ করো না", "ট্যাপ করো না", "কল করো না"
    )

    fun isNegated(input: String): Boolean {
        val lower = input.lowercase(Locale.ROOT).trim()
        if (NEGATION_PREFIXES.any { lower.startsWith(it) }) return true
        return NEGATION_PHRASES.any { lower.contains(it) }
    }
}

class DefaultIntentClassifier : IntentClassifier {

    override suspend fun classify(userInput: String): UserIntent {
        val trimmed = userInput.trim()
        if (trimmed.isEmpty()) {
            return UserIntent.NeedsClarification("User input cannot be empty.")
        }

        val normalized = VoiceCommandNormalizer.normalizeForCommand(trimmed)
        val lower = normalized.lowercase(Locale.ROOT)

        if (NegationDetector.isNegated(lower)) {
            return UserIntent.NeedsClarification(
                "Negated command detected ('$trimmed'). No device action was executed."
            )
        }

        if (isDeviceTaskPattern(lower) || isBengaliDeviceTaskPattern(normalized) || LocalWeatherHelper.isLocalWeatherQuery(lower)) {
            return UserIntent.DeviceTask(originalText = trimmed, actionHint = normalized)
        }

        if (isQuestionPattern(lower)) {
            val conversationalResponse = getConversationalResponse(lower)
            return UserIntent.Conversation(
                text = trimmed,
                response = conversationalResponse ?: generateConversationalResponse(trimmed)
            )
        }

        val conversationalResponse = getConversationalResponse(lower)
        if (conversationalResponse != null || isConversationalPattern(lower)) {
            return UserIntent.Conversation(
                text = trimmed,
                response = conversationalResponse ?: generateConversationalResponse(trimmed)
            )
        }

        return if (containsDeviceKeywords(lower)) {
            UserIntent.DeviceTask(originalText = trimmed, actionHint = trimmed)
        } else {
            UserIntent.Conversation(
                text = trimmed,
                response = generateConversationalResponse(trimmed)
            )
        }
    }

    private fun isDeviceTaskPattern(input: String): Boolean {
        var cleaned = input.lowercase(Locale.ROOT).trim()
        while (cleaned.endsWith("?") || cleaned.endsWith("!") || cleaned.endsWith(".")) {
            cleaned = cleaned.dropLast(1).trim()
        }

        val commandPrefixesToStrip = listOf(
            "can you please ", "could you please ", "would you please ", "will you please ",
            "can you ", "could you ", "would you ", "will you ",
            "please ", "kindly ", "hey jarvix ", "hi jarvix ", "jarvix ",
            "i want you to ", "i need you to ", "do you mind ", "would you mind ",
            "is it possible to ", "are you able to "
        )

        for (p in commandPrefixesToStrip) {
            if (cleaned.startsWith(p)) {
                cleaned = cleaned.removePrefix(p).trim()
                break
            }
        }

        val actionVerbPrefixes = listOf(
            "open ", "launch ", "start ", "run ", "play ",
            "tap ", "click ", "press ", "swipe ", "scroll ",
            "type ", "turn on ", "turn off ", "input ", "enter ",
            "long press ", "long click ", "go back ", "record ",
            "take a photo", "take photo", "click a photo",
            // Universal assistant prefixes
            "call ", "dial ", "ring ", "phone ", "video call ", "whatsapp call ", "telegram call ",
            "whatsapp video call ", "telegram video call ", "make a call ", "make a video call ",
            "send sms ", "send text ", "send message ", "send whatsapp ", "text ", "message ", "whatsapp ",
            "take a screenshot", "take screenshot", "capture screen", "screenshot",
            "flashlight ", "torch ", "switch on ", "switch off ",
            "volume ", "increase volume", "decrease volume", "lower volume", "raise volume",
            "mute ", "unmute ", "silent mode",
            "set alarm", "set an alarm", "alarm for ", "wake me up",
            "set timer", "set a timer", "timer for ",
            "navigate to ", "directions to ", "route to ",
            "search ", "search for ", "look up ", "google ", "find ",
            "read screen", "read my screen", "what is on my screen", "what's on my screen",
            "lock screen", "lock phone", "lock device", "go home", "show notifications", "open notifications", "quick settings", "recent apps"
        )
        if (actionVerbPrefixes.any { cleaned.startsWith(it) }) return true

        val exactMatches = setOf(
            "back", "press back", "go back", "home", "go home", "scroll", "scroll down", "scroll up",
            "turn on", "turn off", "swipe up", "swipe down", "swipe left", "swipe right",
            "click a photo", "take a photo", "take photo", "record video", "record a video",
            "screenshot", "take screenshot", "take a screenshot", "mute", "unmute",
            "flashlight on", "flashlight off", "torch on", "torch off",
            "read screen", "lock screen", "notifications", "quick settings", "recents"
        )
        return cleaned in exactMatches
    }

    private fun isBengaliDeviceTaskPattern(input: String): Boolean {
        val bnActionMarkers = listOf(
            "খোলো", "খুলুন", "খুলবে", "খুলে", "চালু করো", "চালু করুন", "চালাও", "চালান",
            "চালিয়ে দাও", "চালিয়ে দাও", "ট্যাপ করো", "ট্যাপ করুন", "ক্লিক করো", "ক্লিক করুন",
            "স্ক্রল করো", "স্ক্রল করুন", "বন্ধ করো", "বন্ধ করুন", "পিছনে যাও", "ব্যাক করো",
            "টাইপ করো", "লিখো", "ছবি তোলো", "ছবি তুলে", "ফটো তোলো", "ফটো ক্লিক",
            "ভিডিও রেকর্ড", "ভিডিও করো", "ওপেন করো", "ওপেন করুন", "প্লে করো",
            // Universal assistant Bengali markers
            "কল করো", "কল দাও", "ফোন করো", "ডায়াল করো", "ডায়াল করো",
            "ভিডিও কল", "হোয়াটসঅ্যাপে কল", "হোয়াটসঅ্যাপে কল", "টেলিগ্রামে কল",
            "মেসেজ পাঠাও", "টেক্সট করো", "হোয়াটসঅ্যাপ করো", "হোয়াটসঅ্যাপ করো",
            "স্ক্রিনশট", "টর্চ", "ফ্ল্যাশলাইট", "জ্বালাও", "নিভাও",
            "ভলিউম", "সাউন্ড", "মিউট", "অ্যালার্ম", "টাইমার",
            "সার্চ করো", "খোঁজো", "সার্চ করে", "স্ক্রিনে কী আছে", "পড়ে শোনাও", "পড়ে শোনাও",
            "হোমে যাও", "লক করো", "নোটিফিকেশন দেখাও"
        )
        return bnActionMarkers.any { input.contains(it) }
    }

    private fun containsDeviceKeywords(input: String): Boolean {
        return DEVICE_KEYWORD_REGEX.containsMatchIn(input)
    }

    private fun isConversationalPattern(input: String): Boolean {
        if (CONVERSATIONAL_WORD_REGEX.containsMatchIn(input)) return true
        val bnPatterns = listOf("হ্যালো", "কেমন আছো", "তুমি কে", "সাহায্য করো", "কী কী করতে পারো")
        return bnPatterns.any { input.contains(it) }
    }

    private fun isQuestionPattern(input: String): Boolean {
        if (input.endsWith("?")) return true
        val questionStarters = listOf(
            "what ", "why ", "how ", "who ", "where ", "when ", "which ",
            "is ", "are ", "can ", "could ", "would ", "should ",
            "tell ", "explain ", "describe ", "define ", "does ", "do ",
            "কী ", "কিভাবে ", "কেন ", "কোথায় ", "কোথায় "
        )
        return questionStarters.any { input.startsWith(it) }
    }

    private fun getConversationalResponse(input: String): String? {
        return when {
            GREETING_REGEX.containsMatchIn(input) || input.contains("হ্যালো") ->
                "Hello! How can I help you today?"
            input.contains("how are you") || input.contains("কেমন আছো") ->
                "I'm doing well, thank you! Ready to assist you."
            input.contains("who are you") || input.contains("what is your name") || input.contains("তুমি কে") ->
                "I am Jarvis, your hands-free AI assistant."
            input.contains("what can you do") || input.contains("কী কী করতে পারো") ->
                "I can call contacts, send SMS/WhatsApp, take screenshots, toggle flashlight & volume, set alarms/timers, open & automate apps (YouTube/Camera/ChatGPT/Chrome), search the web & discuss topics, and read your screen."
            input.contains("সাহায্য করো") ->
                "অবশ্যই! আমি কল, মেসেজ, স্ক্রিনশট, টর্চ, অ্যালার্ম, YouTube/Camera/ChatGPT/Chrome অটোমেশন ও ওয়েব সার্চ-ডিসকাশন সবই করতে পারি। কী করতে হবে বলুন?"
            input == "thanks" || input == "thank you" || input == "ধন্যবাদ" ->
                "You're welcome!"
            else -> null
        }
    }

    private fun generateConversationalResponse(@Suppress("UNUSED_PARAMETER") input: String): String {
        return NO_PROVIDER_MESSAGE
    }

    companion object {
        const val NO_PROVIDER_MESSAGE =
            "No AI Provider configured. Please set up Cloud API or Local LLM in Settings."

        private val DEVICE_KEYWORD_REGEX = Regex(
            """\b(settings|app|screen|button|menu|search|open|launch|tap|click|swipe|scroll|back|screenshot|flashlight|torch|alarm|timer|call|video call)\b"""
        )
        private val CONVERSATIONAL_WORD_REGEX = Regex(
            """\b(hello|hi|hey|greetings|good morning|good afternoon|good evening|how are you|what can you do|who are you|what is your name|thank you|thanks|bye|goodbye|tell me|what is|who is|why|how|explain|who created|describe|define)\b"""
        )
        private val GREETING_REGEX = Regex("""^(hello|hi|hey)\b""")
    }
}
