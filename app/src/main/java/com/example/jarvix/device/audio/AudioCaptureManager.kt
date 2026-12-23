package com.example.jarvix.device.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Interface/Consumer type for audio frame listeners receiving PCM 16-bit 16kHz frames.
 */
fun interface AudioFrameConsumer {
    fun onAudioFrame(pcmFrame: ShortArray)
}

/**
 * Reusable audio capture engine that manages 16kHz PCM [AudioRecord] streaming,
 * platform DSP effects (AEC & NS), frame delivery to listeners, and pre-roll ring buffering.
 */
class AudioCaptureManager @JvmOverloads constructor(
    private val context: Context? = null,
    val ringBuffer: PreRollRingBuffer = PreRollRingBuffer(),
    private val frameSize: Int = DEFAULT_FRAME_SIZE,
    private val sampleRate: Int = SAMPLE_RATE_16KHZ,
    private val audioSource: Int = MediaRecorder.AudioSource.VOICE_RECOGNITION,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    @Volatile
    private var isRecordingState = false

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var captureScope: CoroutineScope? = null

    private val frameConsumers = CopyOnWriteArrayList<AudioFrameConsumer>()

    val isRecording: Boolean
        get() = isRecordingState

    /**
     * Registers a consumer callback to receive 16kHz PCM audio frames.
     */
    fun registerFrameConsumer(consumer: AudioFrameConsumer) {
        if (!frameConsumers.contains(consumer)) {
            frameConsumers.add(consumer)
        }
    }

    /**
     * Unregisters an existing frame consumer callback.
     */
    fun unregisterFrameConsumer(consumer: AudioFrameConsumer) {
        frameConsumers.remove(consumer)
    }

    /**
     * Clears all registered frame consumers.
     */
    fun clearFrameConsumers() {
        frameConsumers.clear()
    }

    /**
     * Checks whether RECORD_AUDIO permission is granted if [context] was provided.
     */
    fun hasRecordAudioPermission(): Boolean {
        val ctx = context ?: return true
        return try {
            ContextCompat.checkSelfPermission(
                ctx,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Starts audio capture, initializes hardware DSP if available, and launches
     * the 16kHz PCM reading loop on [ioDispatcher].
     *
     * @return true if [AudioRecord] was successfully initialized and started.
     */
    @Synchronized
    fun start(): Boolean {
        if (isRecordingState) return true

        if (!hasRecordAudioPermission()) {
            return false
        }

        try {
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT
            val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
            if (minBufferSize <= 0) return false

            val bufferSize = maxOf(minBufferSize, frameSize * 4)
            val recorder = AudioRecord(
                audioSource,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize
            )

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return false
            }

            audioRecord = recorder
            setupDspEffects(recorder.audioSessionId)

            recorder.startRecording()
            isRecordingState = true

            val scope = CoroutineScope(ioDispatcher + Job())
            captureScope = scope

            scope.launch {
                readLoop(recorder)
            }
            return true
        } catch (_: SecurityException) {
            stop()
            return false
        } catch (_: Throwable) {
            stop()
            return false
        }
    }

    private fun readLoop(recorder: AudioRecord) {
        val frame = ShortArray(frameSize)
        while (captureScope?.isActive == true && isRecordingState) {
            val readCount = try {
                recorder.read(frame, 0, frameSize)
            } catch (_: Throwable) {
                -1
            }

            if (readCount > 0) {
                val frameToDeliver = if (readCount == frameSize) frame.clone() else frame.copyOf(readCount)

                // Write continuously into PreRollRingBuffer
                ringBuffer.write(frameToDeliver)

                // Deliver frame to registered frame consumers
                for (consumer in frameConsumers) {
                    try {
                        consumer.onAudioFrame(frameToDeliver)
                    } catch (_: Throwable) {
                        // Protect capture loop against subscriber exceptions
                    }
                }
            } else if (readCount < 0) {
                break
            }
        }
    }

    private fun setupDspEffects(audioSessionId: Int) {
        if (audioSessionId <= 0) return

        try {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(audioSessionId)?.apply {
                    enabled = true
                }
            }
        } catch (_: Throwable) {
            echoCanceler = null
        }

        try {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(audioSessionId)?.apply {
                    enabled = true
                }
            }
        } catch (_: Throwable) {
            noiseSuppressor = null
        }
    }

    private fun releaseDspEffects() {
        try {
            echoCanceler?.enabled = false
            echoCanceler?.release()
        } catch (_: Throwable) {}
        echoCanceler = null

        try {
            noiseSuppressor?.enabled = false
            noiseSuppressor?.release()
        } catch (_: Throwable) {}
        noiseSuppressor = null
    }

    /**
     * Stops recording, releases hardware DSP resources, and cancels the capture loop coroutine.
     */
    @Synchronized
    fun stop() {
        isRecordingState = false

        captureScope?.cancel()
        captureScope = null

        try {
            audioRecord?.stop()
        } catch (_: Throwable) {}

        try {
            audioRecord?.release()
        } catch (_: Throwable) {}
        audioRecord = null

        releaseDspEffects()
    }

    companion object {
        const val SAMPLE_RATE_16KHZ = 16_000
        const val DEFAULT_FRAME_SIZE = 512 // 512 samples = 32ms at 16kHz PCM mono
    }
}
