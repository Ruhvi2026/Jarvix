package com.example.jarvix.device.wake

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import java.io.IOException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

private val Context.voiceMatchDataStore: DataStore<Preferences> by preferencesDataStore(name = "jarvix_voice_match")

/**
 * Pure-Kotlin local speaker voiceprint extractor & verifier for optional "Hey Jarvis" Voice Match.
 * All audio and derived embeddings stay strictly on-device (never uploaded to the cloud).
 *
 * When Voice Match is skipped or disabled, [VoiceMatchVerifier.matches] returns `true` so
 * normal wake-word detection continues to work seamlessly.
 */
object VoiceMatchMatcher {
    const val REQUIRED_SAMPLES = 3
    const val DEFAULT_SIMILARITY_THRESHOLD = 0.78f
    private const val NUM_BANDS = 16
    private const val FRAME_SIZE = 512

    fun extractEmbedding(pcmSamples: ShortArray): FloatArray {
        val bins = FloatArray(NUM_BANDS)
        if (pcmSamples.size < 64) return bins

        var frameCount = 0
        var offset = 0
        while (offset + FRAME_SIZE <= pcmSamples.size) {
            val frameEnergies = FloatArray(NUM_BANDS)
            for (k in 0 until NUM_BANDS) {
                val freqBin = 2 + k * 6 // Spread across ~60Hz..3100Hz speech bands
                var re = 0.0
                var im = 0.0
                for (n in 0 until FRAME_SIZE step 2) {
                    val sample = pcmSamples[offset + n].toDouble() / 32768.0
                    val window = 0.5 - 0.5 * cos(2.0 * PI * n / FRAME_SIZE)
                    val angle = 2.0 * PI * freqBin * n / FRAME_SIZE
                    re += sample * window * cos(angle)
                    im -= sample * window * kotlin.math.sin(angle)
                }
                val mag = sqrt(re * re + im * im)
                frameEnergies[k] = ln(1.0 + mag).toFloat()
            }
            for (k in 0 until NUM_BANDS) bins[k] += frameEnergies[k]
            frameCount++
            offset += FRAME_SIZE / 2
        }

        if (frameCount == 0) return bins
        for (k in 0 until NUM_BANDS) bins[k] /= frameCount.toFloat()
        return l2Normalize(bins)
    }

    fun averageEmbeddings(samples: List<FloatArray>): FloatArray {
        if (samples.isEmpty()) return FloatArray(NUM_BANDS)
        val dim = samples.first().size
        val sum = FloatArray(dim)
        samples.forEach { vec ->
            for (i in 0 until minOf(dim, vec.size)) sum[i] += vec[i]
        }
        for (i in sum.indices) sum[i] /= samples.size.toFloat()
        return l2Normalize(sum)
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        if (denom <= 1e-9) return 0f
        return (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    fun encodeEmbedding(vec: FloatArray): String = vec.joinToString(",")

    fun decodeEmbedding(raw: String): FloatArray? {
        if (raw.isBlank()) return null
        val parsed = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
        return if (parsed.size >= 4) parsed.toFloatArray() else null
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += v * v
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-6f) return vec
        return FloatArray(vec.size) { vec[it] / norm }
    }
}

class VoiceMatchProfileStore(private val context: Context) {
    companion object {
        private val VOICE_MATCH_ENABLED = booleanPreferencesKey("voice_match_enabled")
        private val VOICE_MATCH_EMBEDDING = stringPreferencesKey("voice_match_embedding")
    }

    private val safeFlow: Flow<Preferences> = context.voiceMatchDataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    val isEnabledFlow: Flow<Boolean> = safeFlow.map { it[VOICE_MATCH_ENABLED] ?: false }
    val embeddingFlow: Flow<FloatArray?> = safeFlow.map { VoiceMatchMatcher.decodeEmbedding(it[VOICE_MATCH_EMBEDDING].orEmpty()) }

    suspend fun saveEnrolledProfile(embeddings: List<FloatArray>) {
        if (embeddings.isEmpty()) return
        val avg = VoiceMatchMatcher.averageEmbeddings(embeddings)
        context.voiceMatchDataStore.edit {
            it[VOICE_MATCH_EMBEDDING] = VoiceMatchMatcher.encodeEmbedding(avg)
            it[VOICE_MATCH_ENABLED] = true
        }
    }

    suspend fun clearProfile() {
        context.voiceMatchDataStore.edit {
            it.remove(VOICE_MATCH_EMBEDDING)
            it[VOICE_MATCH_ENABLED] = false
        }
    }

    suspend fun verifyAudio(pcmSamples: ShortArray, threshold: Float = VoiceMatchMatcher.DEFAULT_SIMILARITY_THRESHOLD): Boolean {
        val enabled = isEnabledFlow.firstOrNull() ?: false
        if (!enabled) return true
        val enrolled = embeddingFlow.firstOrNull() ?: return true
        val candidate = VoiceMatchMatcher.extractEmbedding(pcmSamples)
        return VoiceMatchMatcher.cosineSimilarity(enrolled, candidate) >= threshold
    }
}
