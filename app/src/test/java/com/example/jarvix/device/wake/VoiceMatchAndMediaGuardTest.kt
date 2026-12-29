package com.example.jarvix.device.wake

import com.example.jarvix.device.audio.AudioCaptureManager
import com.example.jarvix.device.audio.VadDetector
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceMatchAndMediaGuardTest {

    private fun sineWavePcm(freqHz: Double, samples: Int = 4096, sampleRate: Int = 16000): ShortArray {
        return ShortArray(samples) { i ->
            (sin(2.0 * PI * freqHz * i / sampleRate) * 18000.0).toInt().toShort()
        }
    }

    @Test
    fun voiceMatch_embeddingSimilarityDistinguishesTonesAndRoundTrips() {
        val voiceA1 = VoiceMatchMatcher.extractEmbedding(sineWavePcm(220.0))
        val voiceA2 = VoiceMatchMatcher.extractEmbedding(sineWavePcm(222.0))
        val voiceB = VoiceMatchMatcher.extractEmbedding(sineWavePcm(1200.0))

        val sameScore = VoiceMatchMatcher.cosineSimilarity(voiceA1, voiceA2)
        val diffScore = VoiceMatchMatcher.cosineSimilarity(voiceA1, voiceB)
        assertTrue("Similar tones should score high ($sameScore)", sameScore > 0.90f)
        assertTrue("Different tones should score lower ($sameScore vs $diffScore)", sameScore > diffScore)

        val avg = VoiceMatchMatcher.averageEmbeddings(listOf(voiceA1, voiceA2))
        val encoded = VoiceMatchMatcher.encodeEmbedding(avg)
        val decoded = VoiceMatchMatcher.decodeEmbedding(encoded)
        assertNotNull(decoded)
        assertEquals(avg.size, decoded!!.size)
    }

    @Test
    fun openWakeWordSpotter_withoutContextIsNotReadyAndReturnsFalse() {
        val spotter = OpenWakeWordSpotter(context = null)
        assertFalse(spotter.isReady())
        assertFalse(spotter.feedPcmFrame(ShortArray(512)))
    }

    @Test
    fun vadGatedWakeWordEngine_doesNotHandOffToSttWhileMediaIsActive() {
        var sttStarted = false
        val fakeStt = object : WakeWordEngine {
            override fun isAvailable(): Boolean = true
            override fun start(onWakeChime: () -> Unit, onCommandCaptured: (String) -> Unit) {
                sttStarted = true
            }
            override fun pause() {}
            override fun resume() {}
            override fun stop() {}
        }
        val alwaysSpeechVad = object : VadDetector {
            override fun isSpeech(pcmFrame512: ShortArray): Float = 0.95f
            override fun resetState() {}
            override fun close() {}
        }
        val engine = VadGatedWakeWordEngine(
            context = null,
            audioCaptureManager = AudioCaptureManager(context = null),
            vadDetector = alwaysSpeechVad,
            keywordSpotter = null,
            sttFallbackEngine = fakeStt,
            speechOnsetFramesRequired = 2,
            isMediaActiveProvider = { true }
        )

        engine.start(onWakeChime = {}, onCommandCaptured = {})
        repeat(5) { engine.onAudioFrame(ShortArray(512) { 1000 }) }

        assertFalse("STT fallback must NOT open while media playback is active", sttStarted)
        engine.stop()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun vadGatedWakeWordEngine_verifiesVoiceMatchSnapshotViaRingBuffer() {
        val enrolledSpeaker = sineWavePcm(220.0)
        val intruderSpeaker = sineWavePcm(1400.0)
        val enrolledEmbedding = VoiceMatchMatcher.extractEmbedding(enrolledSpeaker)

        val alwaysTriggerSpotter = object : KeywordSpotterEngine {
            override fun feedPcmFrame(frame: ShortArray): Boolean = true
            override fun reset() {}
            override fun close() {}
        }

        val capture = AudioCaptureManager(context = null)
        capture.ringBuffer.write(intruderSpeaker)

        var chimeCount = 0
        val engine = VadGatedWakeWordEngine(
            context = null,
            audioCaptureManager = capture,
            keywordSpotter = alwaysTriggerSpotter,
            sttFallbackEngine = null,
            voiceMatchProfileStore = null,
            verifyDispatcher = UnconfinedTestDispatcher()
        )
        engine.setVoiceMatchSnapshotForTest(enabled = true, embedding = enrolledEmbedding)
        engine.start(onWakeChime = { chimeCount++ }, onCommandCaptured = {})

        engine.onAudioFrame(ShortArray(512) { 100 })
        assertEquals("Mismatched speaker in ringBuffer should suppress wake chime", 0, chimeCount)
        assertFalse(engine.isCapturing)

        capture.ringBuffer.clear()
        capture.ringBuffer.write(enrolledSpeaker)
        engine.onAudioFrame(ShortArray(512) { 100 })
        assertEquals("Matching speaker in ringBuffer should allow wake chime", 1, chimeCount)
        assertTrue(engine.isCapturing)
        engine.stop()
    }
}
