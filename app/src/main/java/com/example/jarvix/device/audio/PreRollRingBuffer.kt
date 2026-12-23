package com.example.jarvix.device.audio

/**
 * Thread-safe 16kHz PCM mono ring buffer modeled on Alexa's pre-roll WakeWordIndices design.
 *
 * Holds up to [capacitySamples] short samples (default 32,000 samples = 2.0 seconds at 16,000 Hz).
 * Written samples overwrite the oldest audio when capacity is exceeded.
 * Pure Kotlin class with zero Android platform dependencies for fast JVM unit testing.
 */
class PreRollRingBuffer(
    val capacitySamples: Int = DEFAULT_CAPACITY_SAMPLES
) {
    init {
        require(capacitySamples > 0) { "capacitySamples must be > 0" }
    }

    private val buffer = ShortArray(capacitySamples)
    private var writeIndex = 0
    private var sampleCount = 0

    /**
     * Number of valid audio samples currently held in the ring buffer (0..[capacitySamples]).
     */
    val size: Int
        @Synchronized get() = sampleCount

    /**
     * Whether the ring buffer currently contains no audio samples.
     */
    val isEmpty: Boolean
        @Synchronized get() = sampleCount == 0

    /**
     * Whether the ring buffer has reached full capacity.
     */
    val isFull: Boolean
        @Synchronized get() = sampleCount == capacitySamples

    /**
     * Writes up to [length] short samples into the buffer starting at [offset].
     * Overwrites oldest samples if total written exceeds [capacitySamples].
     */
    @Synchronized
    fun write(samples: ShortArray, offset: Int = 0, length: Int = samples.size - offset) {
        if (length <= 0 || samples.isEmpty() || offset >= samples.size) return
        val validLength = minOf(length, samples.size - offset)
        if (validLength <= 0) return

        var srcOffset = offset
        var remaining = validLength

        if (remaining > capacitySamples) {
            srcOffset += (remaining - capacitySamples)
            remaining = capacitySamples
        }

        while (remaining > 0) {
            val chunk = minOf(remaining, capacitySamples - writeIndex)
            samples.copyInto(
                destination = buffer,
                destinationOffset = writeIndex,
                startIndex = srcOffset,
                endIndex = srcOffset + chunk
            )
            writeIndex = (writeIndex + chunk) % capacitySamples
            srcOffset += chunk
            remaining -= chunk
            sampleCount = minOf(capacitySamples, sampleCount + chunk)
        }
    }

    /**
     * Returns up to [sampleCount] of the most recent samples in chronological (oldest-to-newest) order
     * without clearing or modifying the buffer contents.
     */
    @Synchronized
    fun snapshotLastSamples(sampleCount: Int = capacitySamples): ShortArray {
        if (this.sampleCount == 0 || sampleCount <= 0) return ShortArray(0)
        val countToRead = minOf(sampleCount, this.sampleCount)
        val result = ShortArray(countToRead)

        var readIndex = (writeIndex - countToRead % capacitySamples + capacitySamples) % capacitySamples
        var destOffset = 0
        var remaining = countToRead

        while (remaining > 0) {
            val chunk = minOf(remaining, capacitySamples - readIndex)
            buffer.copyInto(
                destination = result,
                destinationOffset = destOffset,
                startIndex = readIndex,
                endIndex = readIndex + chunk
            )
            destOffset += chunk
            readIndex = (readIndex + chunk) % capacitySamples
            remaining -= chunk
        }

        return result
    }

    /**
     * Returns all currently stored samples in chronological order and clears the ring buffer.
     */
    @Synchronized
    fun drainAndClear(): ShortArray {
        val snapshot = snapshotLastSamples(sampleCount)
        clear()
        return snapshot
    }

    /**
     * Clears all stored samples and resets buffer pointers.
     */
    @Synchronized
    fun clear() {
        writeIndex = 0
        sampleCount = 0
    }

    companion object {
        /** Default capacity of 32,000 samples = 2.0s of 16kHz 16-bit PCM mono audio. */
        const val DEFAULT_CAPACITY_SAMPLES = 32_000
    }
}
