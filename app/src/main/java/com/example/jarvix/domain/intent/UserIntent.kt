package com.example.jarvix.domain.intent

sealed class UserIntent {
    data class Conversation(
        val text: String,
        val response: String? = null
    ) : UserIntent()

    data class DeviceTask(
        val originalText: String,
        val actionHint: String? = null
    ) : UserIntent()

    data class NeedsClarification(
        val reason: String
    ) : UserIntent()
}
