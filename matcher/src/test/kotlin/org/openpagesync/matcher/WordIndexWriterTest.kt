package org.openpagesync.matcher

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class WordIndexWriterTest {
    private fun w(text: String, s: Long, e: Long) = TranscriptWord(text, s, e)

    @Test
    fun appendsAcrossReopensWithoutGaps() {
        val f = File.createTempFile("idx", ".db")
        try {
            WordIndexWriter(JdbcSqlDb(f.path), "de").use {
                assertEquals(0, it.wordCount())
                assertEquals(0L, it.lastEndMs())
                it.append(listOf(w("Hallo", 0, 400), w("Welt", 500, 900)))
            }
            // "app was killed": reopen the same file and keep appending
            WordIndexWriter(JdbcSqlDb(f.path), "en").use {
                assertEquals(2, it.wordCount())
                assertEquals(900L, it.lastEndMs())
                it.append(listOf(w("x-y", 1000, 1200), w("zehn", 1300, 1500)))
                it.setMeta("audio_seconds", "2.0")
            }
            WordIndex.open(f.path).use { idx ->
                assertEquals("de", idx.language) // the schema's language is kept
                assertEquals(2.0, idx.audioSeconds)
                assertEquals(5, idx.wordCount)
                assertEquals(listOf("hallo", "welt", "x", "y", "zehn"), idx.range(0, 10).map { it.w })
                assertEquals(listOf(0, 1, 2, 3, 4), idx.range(0, 10).map { it.pos })
                assertEquals(listOf(1 to 500L), idx.prefixHits("wel"))
                assertEquals(3, idx.positionAt(1100))
            }
        } finally {
            f.delete()
        }
    }

    @Test
    fun failedAppendRollsBack() {
        val db = JdbcSqlDb(":memory:")
        WordIndexWriter(db, "en").use { wr ->
            wr.append(listOf(w("one", 0, 1)))
            try {
                db.transaction {
                    wr.append(listOf(w("two", 2, 3)))
                    error("boom")
                }
            } catch (_: IllegalStateException) {
            }
            assertEquals(1, wr.wordCount())
        }
    }
}
