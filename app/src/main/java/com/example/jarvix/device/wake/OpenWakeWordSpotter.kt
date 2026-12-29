package com.example.jarvix.device.wake

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.FloatBuffer
import java.util.ArrayDeque

/**
 * Lightweight on-device openWakeWord ("Hey Jarvis") pipeline running on the existing
 * `onnxruntime-android` dependency (zero extra JNI/native AAR bloat).
 *
 * Expected assets under `app/src/main/assets/models/`:
 * - `melspectrogram.onnx`
 * - `embedding_model.onnx`
 * - `hey_jarvis_v0.1.onnx`
 *
 * When model files are absent, [isReady] returns `false` and the wake engine safely
 * stays on the media-guarded VAD path without crashing or faking detections.
 */
class OpenWakeWordSpotter @JvmOverloads constructor(
    context: Context? = null,
    private val threshold: Float = DEFAULT_THRESHOLD,
    private val melAssetPath: String = DEFAULT_MEL_MODEL_ASSET,
    private val embeddingAssetPath: String = DEFAULT_EMBEDDING_MODEL_ASSET,
    private val classifierAssetPath: String = DEFAULT_KEYWORD_MODEL_ASSET,
    private val minConsecutiveHits: Int = 2
) : KeywordSpotterEngine {

    private var ortEnv: OrtEnvironment? = null
    private var melSession: OrtSession? = null
    private var embSession: OrtSession? = null
    private var clsSession: OrtSession? = null

    private val pcmWindow = ShortArray(MEL_INPUT_SAMPLES)
    private var pcmWriteIndex = 0
    private val melBuffer = ArrayDeque<FloatArray>(MAX_MEL_FRAMES)
    private val embeddingBuffer = ArrayDeque<FloatArray>(EMBEDDING_WINDOW_FRAMES)
    private var consecutiveHits = 0

    @Volatile
    private var ready = false

    init {
        if (context != null) {
            try {
                val melBytes = context.assets.open(melAssetPath).use { it.readBytes() }
                val embBytes = context.assets.open(embeddingAssetPath).use { it.readBytes() }
                val clsBytes = context.assets.open(classifierAssetPath).use { it.readBytes() }
                if (melBytes.isNotEmpty() && embBytes.isNotEmpty() && clsBytes.isNotEmpty()) {
                    val env = OrtEnvironment.getEnvironment()
                    ortEnv = env
                    melSession = env.createSession(melBytes)
                    embSession = env.createSession(embBytes)
                    clsSession = env.createSession(clsBytes)
                    ready = true
                }
            } catch (_: Throwable) {
                ready = false
                close()
            }
        }
    }

    fun isReady(): Boolean = ready

    override fun feedPcmFrame(frame: ShortArray): Boolean {
        if (!ready || frame.isEmpty()) return false
        val env = ortEnv ?: return false
        val mel = melSession ?: return false
        val emb = embSession ?: return false
        val cls = clsSession ?: return false

        // Accumulate 16kHz PCM until we have one 1280-sample (80ms) step
        for (sample in frame) {
            pcmWindow[pcmWriteIndex++] = sample
            if (pcmWriteIndex >= MEL_INPUT_SAMPLES) {
                pcmWriteIndex = 0
                val score = runPipelineStep(env, mel, emb, cls, pcmWindow)
                if (score >= threshold) {
                    consecutiveHits++
                    if (consecutiveHits >= minConsecutiveHits) {
                        reset()
                        return true
                    }
                } else {
                    consecutiveHits = 0
                }
            }
        }
        return false
    }

    private fun runPipelineStep(
        env: OrtEnvironment,
        mel: OrtSession,
        emb: OrtSession,
        cls: OrtSession,
        samples: ShortArray
    ): Float {
        return try {
            val floatInput = FloatArray(samples.size) { samples[it].toFloat() }
            val melInputName = mel.inputNames.firstOrNull() ?: return 0f
            val melTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatInput), longArrayOf(1, samples.size.toLong()))
            val melRes = try {
                mel.run(mapOf(melInputName to melTensor))
            } finally {
                melTensor.close()
            }
            try {
                val melOut = melRes[0] as? OnnxTensor ?: return 0f
                val melData = melOut.floatBuffer
                melData.rewind()
                val rawMel = FloatArray(melData.remaining())
                melData.get(rawMel)
                val frames = rawMel.size / MEL_BINS
                for (i in 0 until frames) {
                    val row = FloatArray(MEL_BINS) { j -> (rawMel[i * MEL_BINS + j] / 10.0f) + 2.0f }
                    if (melBuffer.size >= MAX_MEL_FRAMES) melBuffer.removeFirst()
                    melBuffer.addLast(row)
                }
            } finally {
                melRes.close()
            }

            if (melBuffer.size < EMBEDDING_INPUT_MEL_FRAMES) return 0f

            val melSlice = FloatArray(EMBEDDING_INPUT_MEL_FRAMES * MEL_BINS)
            val skip = melBuffer.size - EMBEDDING_INPUT_MEL_FRAMES
            var idx = 0
            var outOffset = 0
            for (row in melBuffer) {
                if (idx++ < skip) continue
                System.arraycopy(row, 0, melSlice, outOffset, MEL_BINS)
                outOffset += MEL_BINS
            }

            val embInputName = emb.inputNames.firstOrNull() ?: return 0f
            val embTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(melSlice),
                longArrayOf(1, EMBEDDING_INPUT_MEL_FRAMES.toLong(), MEL_BINS.toLong(), 1)
            )
            val embRes = try {
                emb.run(mapOf(embInputName to embTensor))
            } finally {
                embTensor.close()
            }
            try {
                val embOut = embRes[0] as? OnnxTensor ?: return 0f
                val buf = embOut.floatBuffer
                buf.rewind()
                val vec = FloatArray(buf.remaining())
                buf.get(vec)
                if (embeddingBuffer.size >= EMBEDDING_WINDOW_FRAMES) embeddingBuffer.removeFirst()
                embeddingBuffer.addLast(vec)
            } finally {
                embRes.close()
            }

            if (embeddingBuffer.size < EMBEDDING_WINDOW_FRAMES) return 0f
            val embDim = embeddingBuffer.first().size
            val clsSlice = FloatArray(EMBEDDING_WINDOW_FRAMES * embDim)
            var clsOffset = 0
            for (vec in embeddingBuffer) {
                System.arraycopy(vec, 0, clsSlice, clsOffset, embDim)
                clsOffset += embDim
            }

            val clsInputName = cls.inputNames.firstOrNull() ?: return 0f
            val clsTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(clsSlice),
                longArrayOf(1, EMBEDDING_WINDOW_FRAMES.toLong(), embDim.toLong())
            )
            val clsRes = try {
                cls.run(mapOf(clsInputName to clsTensor))
            } finally {
                clsTensor.close()
            }
            try {
                val out = clsRes[0] as? OnnxTensor ?: return 0f
                val buf = out.floatBuffer
                buf.rewind()
                if (buf.hasRemaining()) buf.get(0).coerceIn(0f, 1f) else 0f
            } finally {
                clsRes.close()
            }
        } catch (_: Throwable) {
            0f
        }
    }

    override fun reset() {
        pcmWriteIndex = 0
        pcmWindow.fill(0)
        melBuffer.clear()
        embeddingBuffer.clear()
        consecutiveHits = 0
    }

    override fun close() {
        ready = false
        try { clsSession?.close() } catch (_: Throwable) {}
        try { embSession?.close() } catch (_: Throwable) {}
        try { melSession?.close() } catch (_: Throwable) {}
        clsSession = null
        embSession = null
        melSession = null
        ortEnv = null
    }

    companion object {
        const val DEFAULT_THRESHOLD = 0.55f
        const val DEFAULT_MEL_MODEL_ASSET = "models/melspectrogram.onnx"
        const val DEFAULT_EMBEDDING_MODEL_ASSET = "models/embedding_model.onnx"
        const val DEFAULT_KEYWORD_MODEL_ASSET = "models/hey_jarvis_v0.1.onnx"

        private const val MEL_INPUT_SAMPLES = 1280 // 80ms at 16kHz
        private const val MEL_BINS = 32
        private const val EMBEDDING_INPUT_MEL_FRAMES = 76
        private const val MAX_MEL_FRAMES = 120
        private const val EMBEDDING_WINDOW_FRAMES = 16
    }
}
