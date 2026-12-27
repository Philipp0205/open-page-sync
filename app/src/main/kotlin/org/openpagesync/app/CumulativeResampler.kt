package org.openpagesync.app

/** Streaming linear resampler to a fixed target rate (16 kHz for vosk) over mono 16-bit pcm. No android imports. */
class CumulativeResampler(private val sourceRate: Int, private val targetRate: Int = 16_000) {
    init {
        require(sourceRate > 0 && targetRate > 0)
    }

    var totalSource: Long = 0
        private set
    var totalTarget: Long = 0
        private set

    /** last source samples of the previous chunk, oldest first; lets interpolation reach across the chunk border. */
    private val history = ShortArray(HISTORY)

    /**
     * Resamples the first [count] samples of [src]. The number of frames returned is computed from the running
     * totals, not rounded per chunk: expectedTotalTarget = round(totalSource * ratio), so the error never exceeds
     * one frame however many chunks are fed.
     */
    fun process(src: ShortArray, count: Int = src.size): ShortArray {
        val newSource = totalSource + count
        val expectedTarget = (newSource * targetRate + sourceRate / 2) / sourceRate
        val n = (expectedTarget - totalTarget).toInt()
        val out = ShortArray(n)
        if (count > 0) {
            for (j in 0 until n) {
                val k = totalTarget + j
                val num = k * sourceRate
                val i0 = num / targetRate - totalSource // chunk-relative index of the left neighbour
                val frac = (num % targetRate).toDouble() / targetRate
                val a = sample(src, count, i0.toInt())
                val b = sample(src, count, i0.toInt() + 1)
                out[j] = (a + (b - a) * frac).toInt().toShort()
            }
            slideHistory(src, count)
        }
        totalSource = newSource
        totalTarget = expectedTarget
        return out
    }

    private fun sample(src: ShortArray, count: Int, i: Int): Int = when {
        i >= count -> src[count - 1].toInt() // the next chunk is not here yet: hold the last sample
        i < 0 -> history[maxOf(HISTORY + i, 0)].toInt()
        else -> src[i].toInt()
    }

    private fun slideHistory(src: ShortArray, count: Int) {
        if (count >= HISTORY) {
            System.arraycopy(src, count - HISTORY, history, 0, HISTORY)
        } else {
            System.arraycopy(history, count, history, 0, HISTORY - count)
            System.arraycopy(src, 0, history, HISTORY - count, count)
        }
    }

    private companion object {
        const val HISTORY = 16
    }
}
