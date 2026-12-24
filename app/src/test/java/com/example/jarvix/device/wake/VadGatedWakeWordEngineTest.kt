package com.example.jarvix.device.wake

import com.example.jarvix.device.audio.AudioCaptureManager
import com.example.jarvix.device.audio.EnergyFallbackVadDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VadGatedWakeWordEngineTest {

    private class FakeKeywordSpotter(
        private val triggerOnFrameCount: Int = 1
    ) : KeywordSpotterEngine {
        var frameCount = 0
        var resetCalled = false

        override fun feedPcmFrame(frame: ShortArray): Boolean {
            frameCount++
            return frameCount == triggerOnFrameCount
        }

        override fun reset() {
            resetCalled = true
        }

        override fun close() {}
    }

    @Test
    fun testPauseResumeStateTransitions() {
        val audioCapture = AudioCaptureManager(context = null)
        val vadDetector = EnergyFallbackVadDetector()
        val spotter = FakeKeywordSpotter()

        val engine = VadGatedWakeWordEngine(
            context = null,
            audioCaptureManager = audioCapture,
            vadDetector = vadDetector,
            keywordSpotter = spotter,
            sttFallbackEngine = null
        )

        assertFalse(engine.isRunning)
        assertFalse(engine.isPaused)

        engine.start(onWakeChime = {}, onCommandCaptured = {})
        assertTrue(engine.isRunning)
        assertFalse(engine.isPaused)

        engine.pause()
        assertTrue(engine.isRunning)
        assertTrue(engine.isPaused)

        engine.resume()
        assertTrue(engine.isRunning)
        assertFalse(engine.isPaused)

        engine.stop()
        assertFalse(engine.isRunning)
        assertFalse(engine.isPaused)
    }

    @Test
    fun testCooldownGating() {
        val audioCapture = AudioCaptureManager(context = null)
        val vadDetector = EnergyFallbackVadDetector()
        val spotter = FakeKeywordSpotter(triggerOnFrameCount = 1)

        var chimeCount = 0
        val engine = VadGatedWakeWordEngine(
            context = null,
            audioCaptureManager = audioCapture,
            vadDetector = vadDetector,
            keywordSpotter = spotter,
            sttFallbackEngine = null,
            cooldownMs = 2000L
        )

        engine.start(
            onWakeChime = { chimeCount++ },
            onCommandCaptured = {}
        )

        val frame = ShortArray(512) { 100 }
        // First frame triggers keyword spotter
        engine.onAudioFrame(frame)
        assertEquals(1, chimeCount)
        assertTrue(engine.isCapturing)

        // Immediately sending another frame should not trigger chime again due to capturing / cooldown
        spotter.frameCount = 0 // force spotter to return true again
        engine.onAudioFrame(frame)
        assertEquals(1, chimeCount)
    }

    @Test
    fun testSilenceEndCaptured() {
        val audioCapture = AudioCaptureManager(context = null)
        val vadDetector = EnergyFallbackVadDetector()
        val spotter = FakeKeywordSpotter(triggerOnFrameCount = 1)

        var commandCapturedFired = false
        val engine = VadGatedWakeWordEngine(
            context = null,
            audioCaptureManager = audioCapture,
            vadDetector = vadDetector,
            keywordSpotter = spotter,
            sttFallbackEngine = null,
            silenceThresholdFrames = 5 // require 5 silence frames for fast test execution
        )

        engine.start(
            onWakeChime = {},
            onCommandCaptured = { commandCapturedFired = true }
        )

        val speechFrame = ShortArray(512) { 100 }
        val silenceFrame = ShortArray(512) { 0 }

        // Trigger wake
        engine.onAudioFrame(speechFrame)
        assertTrue(engine.isCapturing)
        assertFalse(commandCapturedFired)

        // Send silence frames below threshold
        repeat(4) {
            engine.onAudioFrame(silenceFrame)
        }
        assertTrue(engine.isCapturing)
        assertFalse(commandCapturedFired)

        // 5th silence frame completes capture
        engine.onAudioFrame(silenceFrame)
        assertFalse(engine.isCapturing)
        assertTrue(commandCapturedFired)
    }

    @Test
    fun testPausedEngineIgnoresAudioFrames() {
        val audioCapture = AudioCaptureManager(context = null)
        val vadDetector = EnergyFallbackVadDetector()
        val spotter = FakeKeywordSpotter(triggerOnFrameCount = 1)

        var chimeFired = false
        val engine = VadGatedWakeWordEngine(
            context = null,
            audioCaptureManager = audioCapture,
            vadDetector = vadDetector,
            keywordSpotter = spotter,
            sttFallbackEngine = null
        )

        engine.start(
            onWakeChime = { chimeFired = true },
            onCommandCaptured = {}
        )
        engine.pause()

        val speechFrame = ShortArray(512) { 100 }
        engine.onAudioFrame(speechFrame)

        assertFalse(chimeFired)
        assertFalse(engine.isCapturing)
    }

    @Test
    fun testSpeechOnsetHandsOffToSttFallbackAndReleaseCleansUp() {
        val audioCapture = AudioCaptureManager(context = null)
        val vadDetector = EnergyFallbackVadDetector(rmsThreshold = 500.0)
        var fallbackStartCount = 0
        var fallbackStopCount = 0

        val fakeSttFallback = object : WakeWordEngine {
            override fun isAvailable(): Boolean = true
            override fun start(onWakeChime: () -> Unit, onCommandCaptured: (String) -> Unit) {
                fallbackStartCount++
            }
            override fun pause() {}
            override fun resume() {}
            override fun stop() { fallbackStopCount++ }
        }

        val engine = VadGatedWakeWordEngine(
            context = null,
            audioCaptureManager = audioCapture,
            vadDetector = vadDetector,
            keywordSpotter = null,
            sttFallbackEngine = fakeSttFallback,
            speechOnsetFramesRequired = 3
        )

        engine.start(onWakeChime = {}, onCommandCaptured = {})
        assertEquals(0, fallbackStartCount)

        val loudSpeechFrame = ShortArray(512) { 2000 }
        // 2 frames is below speechOnsetFramesRequired = 3
        engine.onAudioFrame(loudSpeechFrame)
        engine.onAudioFrame(loudSpeechFrame)
        assertEquals(0, fallbackStartCount)
        assertFalse(engine.isSttWindowActive)

        // 3rd frame crosses speech onset threshold and hands off to STT window
        engine.onAudioFrame(loudSpeechFrame)
        assertEquals(1, fallbackStartCount)
        assertTrue(engine.isSttWindowActive)

        engine.release()
        assertFalse(engine.isRunning)
        assertEquals(1, fallbackStopCount)
    }
}
