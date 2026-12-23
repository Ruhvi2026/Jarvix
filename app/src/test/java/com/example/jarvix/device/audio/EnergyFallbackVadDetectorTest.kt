package com.example.jarvix.device.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class EnergyFallbackVadDetectorTest {

    @Test
    fun testSilenceReturnsLowProbability() {
        val detector = EnergyFallbackVadDetector(rmsThreshold = 650.0)
        // 512 samples of near-zero background noise (rms ~ 10.0)
        val silenceFrame = ShortArray(512) { (it % 5).toShort() }

        val speechProb = detector.isSpeech(silenceFrame)

        assertTrue("Silence speech probability should be < 0.5, got: $speechProb", speechProb < 0.5f)
    }

    @Test
    fun testSpeechReturnsHighProbability() {
        val detector = EnergyFallbackVadDetector(rmsThreshold = 650.0)
        // 512 samples of high amplitude speech-like sine wave (amplitude 5000, rms > 3000)
        val speechFrame = ShortArray(512) { i ->
            (5000 * sin(2.0 * Math.PI * i / 16.0)).toInt().toShort()
        }

        val speechProb = detector.isSpeech(speechFrame)

        assertTrue("Speech probability should be >= 0.5, got: $speechProb", speechProb >= 0.5f)
    }

    @Test
    fun testEmptyFrameReturnsZero() {
        val detector = EnergyFallbackVadDetector()
        val emptyFrame = ShortArray(0)

        val prob = detector.isSpeech(emptyFrame)

        assertEquals(0.0f, prob, 0.001f)
    }

    @Test
    fun testSileroVadDetectorSafeFallbackWhenModelAbsent() {
        // Passing null context safely triggers modelLoaded = false and fallback to EnergyFallbackVadDetector
        val detector = SileroVadDetector(context = null)

        assertFalse("SileroVadDetector should indicate model is not loaded", detector.isModelLoaded())

        val silenceFrame = ShortArray(512) { 0 }
        val speechFrame = ShortArray(512) { i ->
            (4000 * sin(2.0 * Math.PI * i / 16.0)).toInt().toShort()
        }

        val silenceProb = detector.isSpeech(silenceFrame)
        val speechProb = detector.isSpeech(speechFrame)

        assertTrue("Silence probability should be < 0.5, got: $silenceProb", silenceProb < 0.5f)
        assertTrue("Speech probability should be >= 0.5, got: $speechProb", speechProb >= 0.5f)

        detector.resetState()
        detector.close()
    }
}
