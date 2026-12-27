package org.openpagesync.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CumulativeResamplerTest {
    private fun irregularChunk(rnd: Random) = when (rnd.nextInt(4)) {
        0 -> rnd.nextInt(1, 200)
        1 -> rnd.nextInt(200, 2048)
        2 -> 4096
        else -> rnd.nextInt(1000, 9000)
    }

    @Test
    fun twelveHoursOfIrregularChunksStayWithinOneSample() {
        val srcRate = 22_050
        val dstRate = 16_000
        val totalSource = 12L * 3600 * srcRate // 12 hours
        val rs = CumulativeResampler(srcRate, dstRate)
        val rnd = Random(42)
        val buf = ShortArray(9000)
        var fed = 0L
        var chunks = 0
        var maxDrift = 0.0
        while (fed < totalSource) {
            val n = minOf(irregularChunk(rnd).toLong(), totalSource - fed).toInt()
            rs.process(buf, n)
            fed += n
            chunks++
            assertEquals(Math.round(fed.toDouble() * dstRate / srcRate), rs.totalTarget, "after chunk $chunks")
            maxDrift = maxOf(maxDrift, abs(rs.totalTarget - fed.toDouble() * dstRate / srcRate))
        }
        val exact = Math.round(totalSource.toDouble() * dstRate / srcRate)
        assertEquals(exact, rs.totalTarget)
        assertTrue(maxDrift <= 0.5 + 1e-6, "drift $maxDrift samples")
        println("resampler: $chunks irregular chunks, 12 h, max drift $maxDrift samples")
    }

    @Test
    fun perChunkRoundingDriftsByTensOfSecondsOverTwelveHours() {
        // the bug the cumulative counter fixes: 1000-frame chunks at 44.1 kHz -> 362.8 frames, rounded to 363 each time
        val srcRate = 44_100
        val dstRate = 16_000
        val chunk = 1000
        val chunks = 12L * 3600 * srcRate / chunk
        val naive = chunks * Math.round(chunk.toDouble() * dstRate / srcRate)
        val exact = Math.round(chunks * chunk.toDouble() * dstRate / srcRate)
        val driftSeconds = (naive - exact).toDouble() / dstRate
        println("naive per-chunk rounding: $naive vs exact $exact frames = ${driftSeconds}s drift")
        assertTrue(driftSeconds > 20.0, "naive drift was ${driftSeconds}s")

        // the cumulative resampler on the same chunking stays within one frame (checked on a shorter stretch)
        val rs = CumulativeResampler(srcRate, dstRate)
        val buf = ShortArray(chunk)
        repeat(200_000) { rs.process(buf) }
        assertEquals(Math.round(200_000L * chunk * dstRate.toDouble() / srcRate), rs.totalTarget)
    }

    @Test
    fun outputSizesSumToTheTotal() {
        val rs = CumulativeResampler(44_100)
        val rnd = Random(7)
        var sum = 0L
        var fed = 0L
        repeat(5000) {
            val n = irregularChunk(rnd)
            val out = rs.process(ShortArray(n))
            sum += out.size
            fed += n
        }
        assertEquals(sum, rs.totalTarget)
        assertEquals(Math.round(fed * 16000.0 / 44100), sum)
    }

    @Test
    fun chunkingDoesNotChangeASineWave() {
        val srcRate = 44_100
        val src = ShortArray(srcRate) { (10_000 * sin(2 * PI * 440 * it / srcRate)).toInt().toShort() }
        val whole = CumulativeResampler(srcRate).process(src)

        val rs = CumulativeResampler(srcRate)
        val parts = ArrayList<Short>()
        var i = 0
        val rnd = Random(1)
        while (i < src.size) {
            val n = minOf(rnd.nextInt(50, 3000), src.size - i)
            parts.addAll(rs.process(src.copyOfRange(i, i + n)).toList())
            i += n
        }
        assertEquals(whole.size, parts.size)
        // only the few samples at chunk borders may differ (the next source sample is not known yet)
        val tolerance = 10_000 * 2 * PI * 440 / srcRate * 3 // a few source steps of a 440 Hz tone
        var worst = 0
        for (k in whole.indices) worst = maxOf(worst, abs(whole[k] - parts[k]))
        assertTrue(worst <= tolerance, "worst difference $worst > $tolerance")
        // and the resampled tone itself matches the ideal 16 kHz sine
        for (k in 10 until whole.size - 10) {
            val ideal = 10_000 * sin(2 * PI * 440 * k / 16_000)
            assertTrue(abs(whole[k] - ideal) < 150, "sample $k: ${whole[k]} vs $ideal")
        }
    }

    @Test
    fun upsamplesAndPassesThrough() {
        assertEquals(2000, CumulativeResampler(8000).process(ShortArray(1000)).size)
        val same = CumulativeResampler(16_000)
        val data = ShortArray(100) { it.toShort() }
        assertEquals(data.toList(), same.process(data).toList())
    }

    @Test
    fun emptyChunkProducesNothing() {
        val rs = CumulativeResampler(44_100)
        assertEquals(0, rs.process(ShortArray(0)).size)
        assertEquals(0, rs.totalTarget)
    }
}
