package com.example.jarvix.domain.intent

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceConfirmationParserTest {

    @Test
    fun parse_affirmatives_returnConfirm() {
        listOf("ok", "Okay.", "yes", "haan", "হ্যাঁ", "ঠিক আছে", "call").forEach {
            assertEquals("Expected Confirm for '$it'", VoiceConfirmationReply.Confirm, VoiceConfirmationParser.parse(it))
        }
    }

    @Test
    fun parse_negatives_returnCancel() {
        listOf("no", "cancel", "না", "থাক", "don't call").forEach {
            assertEquals("Expected Cancel for '$it'", VoiceConfirmationReply.Cancel, VoiceConfirmationParser.parse(it))
        }
    }

    @Test
    fun parse_indices_returnSelectIndex() {
        assertEquals(VoiceConfirmationReply.SelectIndex(0), VoiceConfirmationParser.parse("1"))
        assertEquals(VoiceConfirmationReply.SelectIndex(0), VoiceConfirmationParser.parse("first"))
        assertEquals(VoiceConfirmationReply.SelectIndex(1), VoiceConfirmationParser.parse("option 2"))
        assertEquals(VoiceConfirmationReply.SelectIndex(1), VoiceConfirmationParser.parse("second"))
        assertEquals(VoiceConfirmationReply.SelectIndex(1), VoiceConfirmationParser.parse("দ্বিতীয়"))
    }

    @Test
    fun formatSpokenNumberHint_masksMiddleDigits() {
        assertEquals("starting 98, ending 3210", VoiceConfirmationParser.formatSpokenNumberHint("+91 98765-43210"))
        assertEquals("ending 1234", VoiceConfirmationParser.formatSpokenNumberHint("1234"))
    }
}
