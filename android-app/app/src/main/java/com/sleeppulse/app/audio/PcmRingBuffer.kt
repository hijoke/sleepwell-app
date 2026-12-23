package com.sleeppulse.app.audio

/**
 * Fixed-capacity circular PCM-16 buffer for pre-trigger audio capture (default 5 seconds at 16 kHz).
 * Uses only ~160 KB RAM and guarantees we NEVER perform full-night continuous disk recording.
 */
class PcmRingBuffer(val capacitySamples: Int) {
    init {
        require(capacitySamples > 0) { "capacitySamples must be positive" }
    }

    private val buffer = ShortArray(capacitySamples)
    private var writePos = 0
    private var filledSamples = 0

    @Synchronized
    fun write(samples: ShortArray, count: Int = samples.size) {
        val len = count.coerceAtMost(samples.size)
        if (len <= 0) return

        if (len >= capacitySamples) {
            val srcOffset = len - capacitySamples
            System.arraycopy(samples, srcOffset, buffer, 0, capacitySamples)
            writePos = 0
            filledSamples = capacitySamples
            return
        }

        val firstPart = (capacitySamples - writePos).coerceAtMost(len)
        System.arraycopy(samples, 0, buffer, writePos, firstPart)
        val remaining = len - firstPart
        if (remaining > 0) {
            System.arraycopy(samples, firstPart, buffer, 0, remaining)
        }
        writePos = (writePos + len) % capacitySamples
        filledSamples = (filledSamples + len).coerceAtMost(capacitySamples)
    }

    /**
     * Returns buffered samples in strict chronological order (oldest -> newest).
     */
    @Synchronized
    fun snapshotChronological(): ShortArray {
        if (filledSamples == 0) return ShortArray(0)
        val out = ShortArray(filledSamples)
        if (filledSamples < capacitySamples) {
            System.arraycopy(buffer, 0, out, 0, filledSamples)
        } else {
            val tailLen = capacitySamples - writePos
            System.arraycopy(buffer, writePos, out, 0, tailLen)
            if (writePos > 0) {
                System.arraycopy(buffer, 0, out, tailLen, writePos)
            }
        }
        return out
    }

    /**
     * Zero-allocation copy of the newest [maxSamples] samples directly into [dest] in chronological order.
     * Returns actual number of samples copied.
     */
    @Synchronized
    fun copyTailInto(dest: ShortArray, maxSamples: Int): Int {
        val take = minOf(filledSamples, maxSamples, dest.size)
        if (take <= 0) return 0
        val startIdx = ((writePos - take) % capacitySamples + capacitySamples) % capacitySamples
        val firstPart = (capacitySamples - startIdx).coerceAtMost(take)
        System.arraycopy(buffer, startIdx, dest, 0, firstPart)
        val remaining = take - firstPart
        if (remaining > 0) {
            System.arraycopy(buffer, 0, dest, firstPart, remaining)
        }
        return take
    }

    @Synchronized
    fun clear() {
        writePos = 0
        filledSamples = 0
    }

    @Synchronized
    fun size(): Int = filledSamples
}
