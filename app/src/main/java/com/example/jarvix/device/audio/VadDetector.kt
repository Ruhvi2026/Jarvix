package com.example.jarvix.device.audio

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.FloatBuffer

/**
 * Interface for Voice Activity Detection (VAD) returning speech probability scores.
 */
interface VadDetector : Closeable {
    /**
     * Evaluates a 16kHz 16-bit PCM frame (typically 512 samples = 32ms) and
     * returns speech probability in the range [0.0f, 1.0f].
     */
    fun isSpeech(pcmFrame512: ShortArray): Float

    /**
     * Resets internal state (e.g., recurrent state buffers in ML models).
     */
    fun resetState()
}

/**
 * Pure Kotlin RMS-based speech activity scorer used as fallback when ML models
 * are uninitialized or asset files are absent.
 */
class EnergyFallbackVadDetector(
    private val rmsThreshold: Double = 650.0
) : VadDetector {

    override fun isSpeech(pcmFrame512: ShortArray): Float {
        if (pcmFrame512.isEmpty()) return 0.0f
        var sumSquares = 0.0
        for (sample in pcmFrame512) {
            val s = sample.toDouble()
            sumSquares += s * s
        }
        val rms = Math.sqrt(sumSquares / pcmFrame512.size)

        return if (rms < rmsThreshold) {
            // Smoothly scale from 0.0 up to 0.49 for background noise/silence
            ((rms / rmsThreshold) * 0.49).toFloat().coerceIn(0.0f, 0.49f)
        } else {
            // Smoothly scale from 0.50 up to 1.00 for speech
            val excessRatio = (rms - rmsThreshold) / rmsThreshold
            (0.50 + excessRatio * 0.50).toFloat().coerceIn(0.50f, 1.00f)
        }
    }

    override fun resetState() {
        // Energy detector has no recurrent state.
    }

    override fun close() {
        // No native resources to release.
    }
}

/**
 * Silero VAD detector utilizing ONNX Runtime for neural network inference.
 * If the asset is missing, invalid, or fails to initialize, it safely falls back to [EnergyFallbackVadDetector].
 */
class SileroVadDetector @JvmOverloads constructor(
    context: Context? = null,
    assetPath: String = "models/silero_vad.onnx"
) : VadDetector {

    private val fallbackDetector = EnergyFallbackVadDetector()

    private var ortEnvironment: OrtEnvironment? = null
    private var ortSession: OrtSession? = null
    private var stateTensorData = FloatArray(2 * 1 * 64)
    private var srValue = 16000L

    @Volatile
    private var modelLoaded = false

    init {
        if (context != null) {
            try {
                val modelBytes = context.assets.open(assetPath).use { it.readBytes() }
                if (modelBytes.isNotEmpty()) {
                    val env = OrtEnvironment.getEnvironment()
                    val session = env.createSession(modelBytes)
                    this.ortEnvironment = env
                    this.ortSession = session
                    this.modelLoaded = true
                }
            } catch (_: Throwable) {
                // Asset missing, ONNX native library absent (e.g. JVM unit test), or loading failed
                modelLoaded = false
                cleanupOnnx()
            }
        }
    }

    fun isModelLoaded(): Boolean = modelLoaded

    override fun isSpeech(pcmFrame512: ShortArray): Float {
        val session = ortSession
        val env = ortEnvironment
        if (!modelLoaded || session == null || env == null) {
            return fallbackDetector.isSpeech(pcmFrame512)
        }

        return try {
            val numSamples = pcmFrame512.size
            val floatFrame = FloatArray(numSamples) { pcmFrame512[it] / 32768.0f }

            val inputBuffer = FloatBuffer.wrap(floatFrame)
            val inputTensor = OnnxTensor.createTensor(env, inputBuffer, longArrayOf(1, numSamples.toLong()))

            val stateBuffer = FloatBuffer.wrap(stateTensorData)
            val stateTensor = OnnxTensor.createTensor(env, stateBuffer, longArrayOf(2, 1, 64))

            val srTensor = OnnxTensor.createTensor(env, longArrayOf(srValue))

            val inputs = mapOf(
                "input" to inputTensor,
                "state" to stateTensor,
                "sr" to srTensor
            )

            val results = session.run(inputs)
            try {
                val outputOpt = results.get("output")
                val outputTensor = if (outputOpt.isPresent) outputOpt.get() as? OnnxTensor else null
                val probability = if (outputTensor != null) {
                    val buf = outputTensor.floatBuffer
                    buf.rewind()
                    buf.get(0)
                } else {
                    0.0f
                }

                val stateOpt = results.get("state")
                val nextStateTensor = if (stateOpt.isPresent) stateOpt.get() as? OnnxTensor else null
                if (nextStateTensor != null) {
                    val buf = nextStateTensor.floatBuffer
                    buf.rewind()
                    buf.get(stateTensorData, 0, stateTensorData.size)
                }

                probability.coerceIn(0.0f, 1.0f)
            } finally {
                inputTensor.close()
                stateTensor.close()
                srTensor.close()
                results.close()
            }
        } catch (_: Throwable) {
            // Fallback cleanly on inference failure
            fallbackDetector.isSpeech(pcmFrame512)
        }
    }

    override fun resetState() {
        stateTensorData.fill(0.0f)
        fallbackDetector.resetState()
    }

    private fun cleanupOnnx() {
        try {
            ortSession?.close()
        } catch (_: Throwable) {}
        ortSession = null

        try {
            ortEnvironment?.close()
        } catch (_: Throwable) {}
        ortEnvironment = null
    }

    override fun close() {
        cleanupOnnx()
        fallbackDetector.close()
    }
}
