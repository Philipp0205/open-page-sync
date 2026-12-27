package org.openpagesync.app

import org.openpagesync.matcher.Passage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WhereToReadTest {
    private val min = 60_000L
    private fun file(n: Int, mins: Int) = BookFile("content://x/$n", "kapitel 0$n.mp3", mins * min)
    private val multi = Book("1", "Effi Briest", Language.DE, listOf(file(1, 30), file(2, 40), file(3, 20)), pageCount = 300)
    private val single = Book("2", "Alice", Language.EN, listOf(BookFile("content://x/a", "alice.m4b", 100 * min)), pageCount = 200)

    private fun session(title: String?, pos: Long, dur: Long?) = PlayerSession("k", "p", title, null, null, dur, pos, true)

    @Test fun percentSingleFile() {
        val bookMs = BookTime.toBookPosition(single, session("Alice", 25 * min, 100 * min)).bookMs
        assertEquals(25.0, WhereToRead.percent(bookMs, WhereToRead.totalMs(single, 0.0)), 1e-9)
    }

    @Test fun percentMultiFileUsesRunningOffsets() {
        // 10 min into chapter 2 (which starts at 30 min) of a 90 min book
        val pos = BookTime.toBookPosition(multi, session("Kapitel 02", 10 * min, 40 * min))
        assertEquals(40 * min, pos.bookMs)
        assertEquals(40.0 / 90.0 * 100, WhereToRead.percent(pos.bookMs, WhereToRead.totalMs(multi, 0.0)), 1e-9)
        // chapter 3 starts at 70 min
        val third = BookTime.toBookPosition(multi, session("kapitel 03", 4 * min, 20 * min))
        assertEquals(74 * min, third.bookMs)
        assertEquals(PageEstimate(247, 300), WhereToRead.pageEstimate(third.bookMs, 90 * min, 300))
    }

    @Test fun percentMultiFileWholeBookDuration() {
        val pos = BookTime.toBookPosition(multi, session("Effi Briest", 45 * min, 90 * min))
        assertEquals(Assumption.WHOLE_BOOK_DURATION, pos.assumption)
        assertEquals(50.0, WhereToRead.percent(pos.bookMs, 90 * min), 1e-9)
        assertEquals(PageEstimate(151, 300), WhereToRead.pageEstimate(pos.bookMs, 90 * min, 300))
    }

    @Test fun totalFallsBackToIndexAudioLength() {
        val noDurations = single.copy(files = listOf(BookFile("u", "a.m4b", 0)))
        assertEquals(6_000_000L, WhereToRead.totalMs(noDurations, 6000.0))
        assertEquals(100 * min, WhereToRead.totalMs(single, 6000.0 + 1))
        assertEquals(0.0, WhereToRead.percent(5_000, 0), 0.0)
    }

    @Test fun pageEstimateEdges() {
        val total = 100 * min
        assertEquals(PageEstimate(1, 200), WhereToRead.pageEstimate(0, total, 200))
        assertEquals(PageEstimate(100, 200), WhereToRead.pageEstimate(49 * min + 59_000, total, 200))
        assertEquals(PageEstimate(101, 200), WhereToRead.pageEstimate(50 * min, total, 200))
        assertEquals(PageEstimate(200, 200), WhereToRead.pageEstimate(total, total, 200))
        assertEquals(PageEstimate(200, 200), WhereToRead.pageEstimate(total + 5 * min, total, 200))
        assertNull(WhereToRead.pageEstimate(min, total, null))
        assertNull(WhereToRead.pageEstimate(min, total, 0))
        assertNull(WhereToRead.pageEstimate(min, 0, 200))
    }

    @Test fun resultCombinesPercentPageAndPassage() {
        val r = WhereToRead.result(single, 50 * min, 0.0, Passage(50 * min - 30_000, 50 * min, "some words", 2))
        assertEquals(50.0, r.percent, 1e-9)
        assertEquals(PageEstimate(101, 200), r.page)
        assertEquals("some words", r.text)
        assertNull(WhereToRead.result(single.copy(pageCount = null), 50 * min, 0.0, Passage(0, 0, "", 0)).page)
    }

    @Test fun parsePageCount() {
        assertEquals(PageCountInput.Clear, WhereToRead.parsePageCount("  "))
        assertEquals(PageCountInput.Value(312), WhereToRead.parsePageCount(" 312 "))
        assertEquals(PageCountInput.Invalid, WhereToRead.parsePageCount("0"))
        assertEquals(PageCountInput.Invalid, WhereToRead.parsePageCount("abc"))
        assertEquals(PageCountInput.Invalid, WhereToRead.parsePageCount("100000"))
    }

    @Test fun pageCountPersistsAndOldJsonStillLoads() {
        assertEquals(300, LibraryJson.read(LibraryJson.write(listOf(multi))).single().pageCount)
        assertNull(LibraryJson.read(LibraryJson.write(listOf(multi.copy(pageCount = null)))).single().pageCount)
        val old = """{"version":1,"books":[{"id":"x","title":"Old","language":"en","files":[],"status":"DONE"}]}"""
        val b = LibraryJson.read(old).single()
        assertEquals("Old", b.title)
        assertNull(b.pageCount)
    }
}
