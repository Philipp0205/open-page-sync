package org.openpagesync.matcher

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextTest {
    @Test fun normalizeLowercasesStripsPunctuationCollapsesWhitespace() {
        assertEquals("hello world dont stop", Text.normalize("  Hello,   WORLD!\n\"Don't\u2019 stop\" "))
        assertEquals("a b c", Text.normalize("a-b\u2014c"))
        assertEquals("", Text.normalize("...!?"))
    }

    @Test fun normalizeKeepsUnicodeLetters() {
        assertEquals("größe über fuß", Text.normalize("Größe, ÜBER: Fuß."))
        assertEquals(listOf("straße", "käse"), Text.words("Straße Käse"))
    }

    @Test fun queryWordsSkipShortAndStopwords() {
        val text = "The castle of Netherfield was large and the gardens were beautiful, with many wonderful flowers " +
            "growing along every pathway towards distant mountains"
        val q = Text.selectQueryWords(text, "en")
        assertTrue("castle" in q && "netherfield" in q && "gardens" in q)
        assertTrue(q.none { it in Text.STOPWORDS_EN || it.length < 4 }, q.toString())
    }

    @Test fun queryWordsCapAtTwentyDistinctInPageOrder() {
        val text = (1..40).joinToString(" ") { "wordnumber${'a' + it % 20}x$it" } + " wordnumberax1"
        val q = Text.selectQueryWords(text, "en")
        assertEquals(20, q.size)
        assertEquals(q.distinct(), q)
        assertEquals("wordnumberbx1", q.first())
    }

    @Test fun shortAndCommonWordsAreFallbacksRankedLast() {
        val q = Text.selectQueryWords("The old man and the sea went on castle", "en")
        assertEquals("castle", q.first())
        assertTrue(q.size > 1 && q.drop(1).all { it.length < 4 || it in Text.STOPWORDS_EN })
    }

    @Test fun germanStopwords() {
        val q = Text.selectQueryWords(
            "Als Gregor Samsa eines Morgens aus unruhigen Träumen erwachte, fand er sich in seinem Bett zu einem ungeheueren Ungeziefer verwandelt",
            "de",
        )
        assertTrue("gregor" in q && "träumen" in q && "ungeziefer" in q)
        assertTrue("eines" !in q && "seinem" !in q && "einem" !in q)
    }

    @Test fun levenshteinAndSimilarityThreshold() {
        assertEquals(0, Text.levenshtein("abc", "abc"))
        assertEquals(3, Text.levenshtein("kitten", "sitting"))
        assertEquals(2, Text.levenshtein("", "ab"))
        // 1 edit over 10 chars = 0.9, 3 edits over 10 = 0.7 (accepted), 4 over 10 = 0.6 (rejected)
        assertTrue(Text.similarity("netherfield", "netherfeld") >= 0.7)
        assertEquals(0.7, Text.similarity("abcdefghij", "abcdefgxyz"), 1e-9)
        assertTrue(Text.similarity("abcdefghij", "abcdefwxyz") < 0.7)
        assertTrue(Text.similarity("cat", "dog") < 0.7)
        // isSimilar agrees with similarity at the 0.7 boundary and rejects on length alone
        assertTrue(Text.isSimilar("abcdefghij", "abcdefgxyz", 0.7))
        assertTrue(!Text.isSimilar("abcdefghij", "abcdefwxyz", 0.7))
        assertTrue(Text.isSimilar("abcdefghij", "abcdefg", 0.7))   // 3 deletions over 10 = 0.7
        assertTrue(!Text.isSimilar("abcdefghij", "abcdef", 0.7))   // 4 over 10 = 0.6
    }
}
