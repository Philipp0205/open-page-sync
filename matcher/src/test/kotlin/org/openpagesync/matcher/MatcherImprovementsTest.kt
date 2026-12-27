package org.openpagesync.matcher

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** slice 2 matcher changes: early-position fix, german compounds, more candidates, ocr tsv end to end. */
class MatcherImprovementsTest {
    private fun transcript(lang: String, n: Int, plant: Map<Int, String>, filler: String = "filler"): Transcript {
        val words = ArrayList<String>()
        for (i in 0 until n) words.add("$filler${i % 7}")
        for ((at, text) in plant) text.split(' ').forEachIndexed { k, w -> words[at + k] = w }
        return Transcript(lang, n * 0.4, words.mapIndexed { i, w -> TranscriptWord(w, i * 400L, i * 400L + 350) })
    }

    private val passage = "castle garden ancient window silver mountain river thunder"
    private val query = passage.split(' ')

    // ---- early-position bias

    @Test fun strayEarlyMatchDoesNotPullTheStartEarlier() {
        // "castle" also appears 20 words (8 s) before the passage; the reported start must be the passage's
        val t = transcript("en", 1500, mapOf(480 to "castle", 500 to passage))
        WordIndex.build(t).use { idx ->
            val r = Matcher(idx).match(query)
            assertEquals(500 * 400L, r.first().startMs)
        }
    }

    @Test fun chainStartPrefersTheLongestCompactChain() {
        // query word 0 matches at 10 and 100, words 1..3 match at 101..103
        assertEquals(100, Matcher(WordIndex.build(transcript("en", 10, emptyMap()))).chainStart(
            listOf(listOf(10, 100), listOf(101), listOf(102), listOf(103))))
    }

    @Test fun chainStartOnNoMatchesIsNull() {
        assertNull(Matcher(WordIndex.build(transcript("en", 10, emptyMap()))).chainStart(listOf(emptyList(), emptyList())))
    }

    @Test fun equalChainsKeepTheDenserOne() {
        val m = Matcher(WordIndex.build(transcript("en", 10, emptyMap())))
        // two chains of length 3: spread out (0, 8, 16) and dense (30, 31, 32)
        assertEquals(30, m.chainStart(listOf(listOf(0, 30), listOf(8, 31), listOf(16, 32))))
    }

    // ---- german compounds

    @Test fun compoundMatchUsesPrefixSuffixAndRatioGuard() {
        assertTrue(Text.compoundMatch("kaffee", "kaffeetasse"))
        assertTrue(Text.compoundMatch("kaffeetasse", "kaffee"))
        assertTrue(Text.compoundMatch("tasse", "teetasse"))
        assertFalse(Text.compoundMatch("haus", "hausmeisterei"))      // ratio below one half
        assertFalse(Text.compoundMatch("fen", "fensterbrett"))        // too short
        assertFalse(Text.compoundMatch("kaffee", "tasse"))            // neither is >= 8 chars
        assertFalse(Text.compoundMatch("fenstertuer", "fensterturm")) // not prefix/suffix of each other
    }

    @Test fun compoundStemOnlyForLongGermanWords() {
        assertEquals("kaffee", Text.compoundStem("kaffeetasse", "de"))
        assertNull(Text.compoundStem("kaffeetasse", "en"))
        assertNull(Text.compoundStem("tasse", "de"))
    }

    @Test fun queryWordMatchesTwoAdjacentTranscriptWords() {
        val words = listOf("der", "kaffee", "tasse", "stand")
        val de = Matcher.matchPositions(listOf("kaffeetasse"), words, "de", 0.7)
        assertTrue(1 in de[0])
        val en = Matcher.matchPositions(listOf("kaffeetasse"), listOf("der", "kaf", "fee", "tasse"), "en", 0.7)
        assertTrue(en[0].isEmpty())
    }

    @Test fun transcriptWordMatchesTwoAdjacentQueryWords() {
        val de = Matcher.matchPositions(listOf("haus", "meister"), listOf("der", "hausmeister", "kam"), "de", 0.7)
        assertEquals(listOf(1), de[0])
        assertEquals(listOf(1), de[1])
        val en = Matcher.matchPositions(listOf("haus", "meister"), listOf("der", "hausmeister", "kam"), "en", 0.7)
        assertTrue(en[0].isEmpty() && en[1].isEmpty())
    }

    @Test fun germanPageWithJoinedCompoundsStillMatchesASplitTranscript() {
        val t = transcript("de", 1500, mapOf(600 to "kaffee tasse schlaf zimmer schreib tisch lampe fenster"))
        WordIndex.build(t).use { idx ->
            val q = listOf("kaffeetasse", "schlafzimmer", "schreibtisch", "lampe", "fenster")
            val r = Matcher(idx).match(q)
            assertEquals(600 * 400L, r.first().startMs)
            assertEquals(1.0, r.first().score, 1e-9)
        }
    }

    // ---- candidates

    @Test fun returnsUpToEightCandidates() {
        val plant = (0 until 10).associate { 200 + it * 300 to passage }
        WordIndex.build(transcript("en", 3500, plant)).use { idx ->
            val r = Matcher(idx).match(query)
            assertEquals(8, r.size)
            assertEquals(r.map { it.startMs }.distinct().size, r.size)
        }
    }

    // ---- ocr tsv end to end (public domain page: Pride and Prejudice, rendered and OCRed in the spike)

    @Test fun tesseractTsvPageMatchesTheTranscriptSlice() {
        val transcript = Transcript.parse(javaClass.getResource("/en_slice.json")!!.readText())
        val page = PageFilter.parseTsv(javaClass.getResource("/en_p002.ocr.tsv")!!.readText())
        val text = PageFilter.text(PageFilter.filter(page))
        assertFalse(text.contains("PRIDE AND PREJUDICE")) // running header dropped
        WordIndex.build(transcript).use { idx ->
            val r = Matcher(idx).match(text)
            val generally = transcript.words.first { it.w == "generally" }.s
            assertTrue(r.isNotEmpty())
            assertTrue(kotlin.math.abs(r.first().startMs - generally) <= 15_000, "got ${r.first().startMs} near $generally")
        }
    }
}
