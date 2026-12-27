package org.openpagesync.matcher

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MatcherTest {
    /** 3000 filler words at 400 ms each; distinctive passages are planted at known word positions. */
    private fun synthetic(): Transcript {
        val words = ArrayList<String>()
        for (i in 0 until 3000) words.add("filler${i % 7}")
        fun plant(at: Int, text: String) { text.split(' ').forEachIndexed { k, w -> words[at + k] = w } }
        plant(500, "castle garden ancient window silver mountain river thunder forest lantern harvest meadow")
        plant(2000, "castle garden ancient window silver mountain river thunder forest lantern harvest meadow")
        plant(1200, "castle garden ancient")  // only 3 distinct words: below the window threshold
        plant(1700, "violin copper lantern orchard blanket pillow compass feather")
        return Transcript("en", 3000 * 0.4, words.mapIndexed { i, w -> TranscriptWord(w, i * 400L, i * 400L + 350) })
    }

    private val query = listOf("castle", "garden", "ancient", "window", "silver", "mountain", "river", "thunder")

    @Test fun phase1PrefixSearchFindsPlurals() {
        WordIndex.build(synthetic()).use { idx ->
            val hits = Matcher(idx).searchPrefixes(listOf("castl", "gardens", "zzzz"))
            assertEquals(listOf(500, 1200, 2000), hits[0].map { it.first }.sorted())
            assertTrue(hits[1].isEmpty()) // prefix of the query, not of the transcript word
            assertTrue(hits[2].isEmpty())
        }
    }

    @Test fun phase2KeepsOnlyWindowsWithFourDistinctWords() {
        WordIndex.build(synthetic()).use { idx ->
            val m = Matcher(idx)
            val cands = m.groupWindows(query, m.searchPrefixes(query))
            assertTrue(cands.isNotEmpty())
            assertTrue(cands.all { it.distinct >= 4 })
            val starts = cands.map { it.windowStart }
            assertTrue(starts.any { it in 170_000..200_000 })   // passage at word 500 = 200 s
            assertTrue(starts.any { it in 770_000..800_000 })   // passage at word 2000 = 800 s
            assertTrue(starts.none { it in 470_000..490_000 })  // word 1200 = 480 s, only 3 words
        }
    }

    @Test fun phase3ScoresFuzzyWordsAndReturnsPassageStart() {
        WordIndex.build(synthetic()).use { idx ->
            val m = Matcher(idx)
            // OCR-style errors: 1 edit each, still >= 0.7 similar
            val noisy = listOf("castle", "gardan", "ancient", "wlndow", "silver", "mountain", "rlver", "thunder")
            val results = m.match(noisy)
            assertTrue(results.isNotEmpty())
            val top = results.first()
            assertEquals(1.0, top.score, 1e-9)
            assertEquals(500 * 400L, top.startMs)
        }
    }

    @Test fun phase3RejectsBelowHalfScore() {
        WordIndex.build(synthetic()).use { idx ->
            // only 3 of 8 words present near 1200..: and the rest absent
            val m = Matcher(idx)
            val q = listOf("castle", "garden", "ancient", "xylophone", "quasar", "zeppelin", "walrus", "yonder")
            assertTrue(m.match(q).isEmpty())
        }
    }

    @Test fun duplicatesWithin30sAreMerged() {
        WordIndex.build(synthetic()).use { idx ->
            val results = Matcher(idx).match(query)
            assertEquals(2, results.size)
            val starts = results.map { it.startMs }.sorted()
            assertEquals(listOf(200_000L, 800_000L), starts)
            for (a in starts) for (b in starts) if (a != b) assertTrue(kotlin.math.abs(a - b) >= 30_000)
        }
    }

    @Test fun topFiveByScore() {
        val words = ArrayList<String>()
        for (i in 0 until 4000) words.add("filler${i % 5}")
        val base = listOf("castle", "garden", "ancient", "window", "silver", "mountain", "river", "thunder")
        for ((n, at) in listOf(100, 500, 900, 1300, 1700, 2100, 2500).withIndex()) {
            base.take(8 - n).forEachIndexed { k, w -> words[at + k] = w }
        }
        // scores: 8/8, 7/8, 6/8, 5/8, 4/8(=0.5), 3/8 (dropped, and below 4 distinct only once n>=5)
        val t = Transcript("en", 4000 * 0.4, words.mapIndexed { i, w -> TranscriptWord(w, i * 400L, i * 400L + 300) })
        WordIndex.build(t).use { idx ->
            val r = Matcher(idx).match(base)
            assertEquals(5, r.size)
            assertEquals(listOf(100, 500, 900, 1300, 1700).map { it * 400L }, r.map { it.startMs })
            assertEquals(r.map { it.score }.sortedDescending(), r.map { it.score })
        }
    }

    @Test fun matchTakesOcrTextEndToEnd() {
        WordIndex.build(synthetic()).use { idx ->
            val r = Matcher(idx).match("The Castle, the garden; an ancient window... silver mountain? River thunder!")
            assertNotNull(r.firstOrNull())
            assertEquals(200_000L, r.first().startMs)
        }
    }

    @Test fun reverseLookupGivesSnippetAndPercent() {
        WordIndex.build(synthetic()).use { idx ->
            val r = Matcher(idx).reverse(200_000L)
            assertTrue(r.snippet.contains("castle garden ancient"))
            assertEquals(200.0 / 1200.0 * 100, r.percent, 1e-6)
            assertEquals(60, r.snippet.split(' ').size)
            assertEquals(500, idx.positionAt(200_000L))
            assertEquals(500, idx.positionAt(200_399L))
            assertEquals(0, idx.positionAt(0))
            assertEquals(2999, idx.positionAt(10_000_000L))
        }
    }

    @Test fun reverseNearStartAndEndClampsSnippet() {
        WordIndex.build(synthetic()).use { idx ->
            val m = Matcher(idx)
            assertTrue(m.reverse(0).snippet.isNotEmpty())
            val end = m.reverse(1_199_000L)
            assertTrue(end.snippet.isNotEmpty())
            assertTrue(end.percent < 100.0)
        }
    }

    @Test fun passageEndsAtTheCurrentWordAndCoversThirtySeconds() {
        WordIndex.build(synthetic()).use { idx ->
            // word 510 ("harvest" planted at 500 + 10) starts at 204_000 ms
            val p = Matcher(idx).passageEndingAt(204_000L)
            assertTrue(p.text.endsWith("lantern harvest"), p.text)
            assertEquals(204_000L, p.endMs)
            assertEquals(174_000L, p.startMs) // exactly 30 s back, 75 gaps of 400 ms
            assertEquals(76, p.wordCount)
            assertEquals(76, p.text.split(' ').size)
            assertTrue(!p.text.contains("meadow")) // the word after "now" is not shown
        }
    }

    @Test fun passageUsesTheWordStartingAtOrBeforeThePosition() {
        WordIndex.build(synthetic()).use { idx ->
            val p = Matcher(idx).passageEndingAt(204_300L)
            assertEquals(204_000L, p.endMs)
        }
    }

    @Test fun passageNearStartIsShortAndAtTheEndStopsAtLastWord() {
        WordIndex.build(synthetic()).use { idx ->
            val m = Matcher(idx)
            val start = m.passageEndingAt(0)
            assertEquals(1, start.wordCount)
            assertEquals(0L, start.startMs)
            val early = m.passageEndingAt(4_000L) // word 10: words 0..10
            assertEquals(11, early.wordCount)
            assertEquals(0L, early.startMs)
            val end = m.passageEndingAt(1_199_600L) // the last word (word 2999)
            assertEquals(1_199_600L, end.endMs)
            assertEquals(76, end.wordCount)
            val past = m.passageEndingAt(10_000_000L) // far past the end: only the last word is within reach
            assertEquals(1_199_600L, past.endMs)
            assertEquals(1, past.wordCount)
        }
    }

    @Test fun passageIsEmptyBeforeFirstWordOrWithoutWords() {
        val late = Transcript("en", 10.0, listOf(TranscriptWord("one", 5_000, 5_300), TranscriptWord("two", 5_400, 5_700)))
        WordIndex.build(late).use { idx ->
            assertEquals(0, Matcher(idx).passageEndingAt(1_000L).wordCount)
            assertEquals("one two", Matcher(idx).passageEndingAt(6_000L).text)
        }
        WordIndex.build(Transcript("en", 0.0, emptyList())).use { assertEquals("", Matcher(it).passageEndingAt(0).text) }
    }
}
