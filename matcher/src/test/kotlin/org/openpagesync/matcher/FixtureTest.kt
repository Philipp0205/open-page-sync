package org.openpagesync.matcher

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Uses a slice of a real vosk transcript (LibriVox, Pride and Prejudice ch. 6, public domain). */
class FixtureTest {
    private val transcript = Transcript.parse(javaClass.getResource("/en_slice.json")!!.readText())

    private fun startOf(word: String, nth: Int = 0): Long = transcript.words.filter { it.w == word }[nth].s

    @Test fun fixtureIsLoaded() {
        assertTrue(transcript.words.size > 400)
        assertEquals("en", transcript.language)
    }

    @Test fun pageTextFindsTheRightPassage() {
        // printed text of the passage, with OCR-like damage (ll->l, rn->m)
        val ocr = "it was generally evident whenever they met, that he did admire her; and to her it was " +
            "equally evident that Jane was yielding to the preference, which she had begun to entertain for " +
            "hirn from the very first, and was in a way to be very much in love"
        WordIndex.build(transcript).use { idx ->
            val results = Matcher(idx).match(ocr)
            assertTrue(results.isNotEmpty())
            val expected = startOf("generally")
            val best = results.first()
            assertTrue(kotlin.math.abs(best.startMs - expected) <= 15_000, "got ${best.startMs}, expected near $expected")
            assertTrue(best.score >= 0.5)
        }
    }

    @Test fun reverseLookupOnFixture() {
        WordIndex.build(transcript).use { idx ->
            val at = startOf("yielding")
            val r = Matcher(idx).reverse(at)
            assertTrue(r.snippet.contains("yielding"))
            assertTrue(r.snippet.contains("preference"))
            assertEquals(at / (transcript.audioSeconds * 1000) * 100, r.percent, 1e-6)
        }
    }
}
