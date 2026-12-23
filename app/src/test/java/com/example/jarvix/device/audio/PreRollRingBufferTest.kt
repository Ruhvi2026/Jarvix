package com.example.jarvix.device.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PreRollRingBufferTest {

    private lateinit var ringBuffer: PreRollRingBuffer

    @Before
    fun setUp() {
        ringBuffer = PreRollRingBuffer(capacitySamples = 10)
    }

    @Test
    fun emptyBuffer_returnsEmptySnapshotAndZeroSize() {
        assertTrue(ringBuffer.isEmpty)
        assertFalse(ringBuffer.isFull)
        assertEquals(0, ringBuffer.size)

        val snapshot = ringBuffer.snapshotLastSamples()
        assertEquals(0, snapshot.size)

        val drained = ringBuffer.drainAndClear()
        assertEquals(0, drained.size)
    }

    @Test
    fun write_withinCapacity_maintainsChronologicalOrder() {
        val input = shortArrayOf(1, 2, 3, 4, 5)
        ringBuffer.write(input)

        assertEquals(5, ringBuffer.size)
        assertFalse(ringBuffer.isEmpty)
        assertFalse(ringBuffer.isFull)

        val snapshot = ringBuffer.snapshotLastSamples()
        assertArrayEquals(shortArrayOf(1, 2, 3, 4, 5), snapshot)
    }

    @Test
    fun write_partialRead_returnsRequestedSampleCount() {
        val input = shortArrayOf(10, 20, 30, 40, 50, 60, 70, 80)
        ringBuffer.write(input)

        val snapshot3 = ringBuffer.snapshotLastSamples(3)
        assertArrayEquals(shortArrayOf(60, 70, 80), snapshot3)

        val snapshot5 = ringBuffer.snapshotLastSamples(5)
        assertArrayEquals(shortArrayOf(40, 50, 60, 70, 80), snapshot5)

        // Requesting more than current size returns all available
        val snapshot20 = ringBuffer.snapshotLastSamples(20)
        assertArrayEquals(shortArrayOf(10, 20, 30, 40, 50, 60, 70, 80), snapshot20)
    }

    @Test
    fun write_wraparoundOverflow_dropsOldestSamplesCorrectly() {
        // Capacity is 10. Write 15 samples: 1..15
        val batch1 = shortArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        ringBuffer.write(batch1)
        val batch2 = shortArrayOf(9, 10, 11, 12, 13, 14, 15)
        ringBuffer.write(batch2)

        assertEquals(10, ringBuffer.size)
        assertTrue(ringBuffer.isFull)

        // Last 10 samples in chronological order are 6..15
        val expected = shortArrayOf(6, 7, 8, 9, 10, 11, 12, 13, 14, 15)
        val snapshot = ringBuffer.snapshotLastSamples()
        assertArrayEquals(expected, snapshot)
    }

    @Test
    fun write_withOffsetAndLength_writesSpecifiedSegmentOnly() {
        val source = shortArrayOf(100, 200, 1, 2, 3, 4, 300, 400)
        ringBuffer.write(source, offset = 2, length = 4)

        assertEquals(4, ringBuffer.size)
        val snapshot = ringBuffer.snapshotLastSamples()
        assertArrayEquals(shortArrayOf(1, 2, 3, 4), snapshot)
    }

    @Test
    fun write_singleChunkExceedingCapacity_keepsLatestCapacitySamples() {
        // Write 15 samples in one call into capacity-10 buffer
        val largeInput = ShortArray(15) { (it + 1).toShort() } // 1..15
        ringBuffer.write(largeInput)

        assertEquals(10, ringBuffer.size)
        assertTrue(ringBuffer.isFull)

        val expected = shortArrayOf(6, 7, 8, 9, 10, 11, 12, 13, 14, 15)
        val snapshot = ringBuffer.snapshotLastSamples()
        assertArrayEquals(expected, snapshot)
    }

    @Test
    fun drainAndClear_returnsSnapshotAndResetsBuffer() {
        ringBuffer.write(shortArrayOf(10, 20, 30, 40))
        assertEquals(4, ringBuffer.size)

        val drained = ringBuffer.drainAndClear()
        assertArrayEquals(shortArrayOf(10, 20, 30, 40), drained)

        assertEquals(0, ringBuffer.size)
        assertTrue(ringBuffer.isEmpty)
        assertEquals(0, ringBuffer.snapshotLastSamples().size)
    }

    @Test
    fun clear_resetsState() {
        ringBuffer.write(shortArrayOf(5, 10, 15))
        assertFalse(ringBuffer.isEmpty)

        ringBuffer.clear()
        assertTrue(ringBuffer.isEmpty)
        assertEquals(0, ringBuffer.size)
        assertEquals(0, ringBuffer.snapshotLastSamples().size)
    }
}
