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
    private var stateShape = longArrayOf(2, 1, 64)
    private var stateOutputName = "state"
    private var usesLegacyHc = false
    private var hTensorData = FloatArray(2 * 1 * 64)
    private var cTensorData = FloatArray(2 * 1 * 64)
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
                    configureSessionMetadata(session)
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

    private fun configureSessionMetadata(session: OrtSession) {
        val inputNames = session.inputNames
        val outputNames = session.outputNames
        if ("h" in inputNames && "c" in inputNames) {
            usesLegacyHc = true
            hTensorData = FloatArray(2 * 1 * 64)
            cTensorData = FloatArray(2 * 1 * 64)
            return
        }
        usesLegacyHc = false
        val stateInfo = session.inputInfo["state"]?.info as? ai.onnxruntime.TensorInfo
        val shape = stateInfo?.shape
        if (shape != null && shape.size == 3 && shape[2] > 0L) {
            val dim0 = if (shape[0] > 0L) shape[0] else 2L
            val dim1 = if (shape[1] > 0L) shape[1] else 1L
            val dim2 = shape[2]
            stateShape = longArrayOf(dim0, dim1, dim2)
            stateTensorData = FloatArray((dim0 * dim1 * dim2).toInt())
        } else {
            // Default to Silero VAD v5 [2, 1, 128] if stateN output is present, else v4 [2, 1, 64]
            val dim2 = if ("stateN" in outputNames) 128L else 64L
            stateShape = longArrayOf(2L, 1L, dim2)
            stateTensorData = FloatArray((2L * 1L * dim2).toInt())
        }
        stateOutputName = if ("stateN" in outputNames) "stateN" else "state"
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
            val srTensor = OnnxTensor.createTensor(env, longArrayOf(srValue))
            val allocated = mutableListOf<OnnxTensor>(inputTensor, srTensor)

            val inputs = if (usesLegacyHc) {
                val hTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(hTensorData), longArrayOf(2, 1, 64))
                val cTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(cTensorData), longArrayOf(2, 1, 64))
                allocated.add(hTensor)
                allocated.add(cTensor)
                mapOf("input" to inputTensor, "sr" to srTensor, "h" to hTensor, "c" to cTensor)
            } else {
                val stateTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(stateTensorData), stateShape)
                allocated.add(stateTensor)
                mapOf("input" to inputTensor, "state" to stateTensor, "sr" to srTensor)
            }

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

                if (usesLegacyHc) {
                    results.get("hn").takeIf { it.isPresent }?.get()?.let { it as? OnnxTensor }?.floatBuffer?.let { buf ->
                        buf.rewind()
                        buf.get(hTensorData, 0, minOf(hTensorData.size, buf.remaining()))
                    }
                    results.get("cn").takeIf { it.isPresent }?.get()?.let { it as? OnnxTensor }?.floatBuffer?.let { buf ->
                        buf.rewind()
                        buf.get(cTensorData, 0, minOf(cTensorData.size, buf.remaining()))
                    }
                } else {
                    val stateOpt = results.get(stateOutputName)
                    val nextStateTensor = if (stateOpt.isPresent) stateOpt.get() as? OnnxTensor else null
                    if (nextStateTensor != null) {
                        val buf = nextStateTensor.floatBuffer
                        buf.rewind()
                        buf.get(stateTensorData, 0, minOf(stateTensorData.size, buf.remaining()))
                    }
                }

                probability.coerceIn(0.0f, 1.0f)
            } finally {
                allocated.forEach { try { it.close() } catch (_: Throwable) {} }
                results.close()
            }
        } catch (_: Throwable) {
            // Fallback cleanly on inference failure
            fallbackDetector.isSpeech(pcmFrame512)
        }
    }

    override fun resetState() {
        stateTensorData.fill(0.0f)
        hTensorData.fill(0.0f)
        cTensorData.fill(0.0f)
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
