package org.openpagesync.app

/** "about page [page] of [of]" */
data class PageEstimate(val page: Int, val of: Int)

/** What the where-to-read screen shows for one player position. [text] is empty when the transcript has nothing there. */
data class WhereToReadResult(
    val bookMs: Long,
    val percent: Double,
    val passageStartMs: Long,
    val text: String,
    val page: PageEstimate?,
)

/** Audio to page: pure helpers (no android, no index access). */
object WhereToRead {
    /** The book's total duration; the index audio length is the fallback when the files report none. */
    fun totalMs(book: Book, indexAudioSeconds: Double): Long =
        if (book.totalMs > 0) book.totalMs else (indexAudioSeconds * 1000).toLong().coerceAtLeast(0)

    /** 0..100; 0 when the total is unknown. */
    fun percent(bookMs: Long, totalMs: Long): Double =
        if (totalMs > 0) (bookMs.toDouble() / totalMs * 100.0).coerceIn(0.0, 100.0) else 0.0

    /** Linear estimate: the page the book position falls on, 1..[pageCount]. Null without a usable page count or total. */
    fun pageEstimate(bookMs: Long, totalMs: Long, pageCount: Int?): PageEstimate? {
        if (pageCount == null || pageCount <= 0 || totalMs <= 0) return null
        val page = (bookMs.coerceIn(0, totalMs).toDouble() / totalMs * pageCount).toInt() + 1
        return PageEstimate(page.coerceAtMost(pageCount), pageCount)
    }

    fun result(book: Book, bookMs: Long, indexAudioSeconds: Double, passage: org.openpagesync.matcher.Passage): WhereToReadResult {
        val total = totalMs(book, indexAudioSeconds)
        return WhereToReadResult(bookMs, percent(bookMs, total), passage.startMs, passage.text, pageEstimate(bookMs, total, book.pageCount))
    }

    /** Parses the page count field: a whole number from 1 to 99999, or null (blank clears it). Returns Result-like pair. */
    fun parsePageCount(input: String): PageCountInput {
        val t = input.trim()
        if (t.isEmpty()) return PageCountInput.Clear
        val n = t.toIntOrNull() ?: return PageCountInput.Invalid
        return if (n in 1..99_999) PageCountInput.Value(n) else PageCountInput.Invalid
    }
}

sealed interface PageCountInput {
    data object Clear : PageCountInput
    data object Invalid : PageCountInput
    data class Value(val pages: Int) : PageCountInput
}
