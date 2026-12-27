package org.openpagesync.matcher

data class IndexedWord(val pos: Int, val w: String, val s: Long, val e: Long)

/**
 * Appends words to a word index (creating the schema if needed). Used by the on-device transcriber, which
 * writes while it decodes, and by [WordIndex.build].
 */
class WordIndexWriter(private val db: SqlDb, language: String = "en") : AutoCloseable {
    init {
        val exists = db.query("SELECT name FROM sqlite_master WHERE name = 'words'") { it.string(0) }.isNotEmpty()
        if (!exists) {
            db.execute("CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY, v TEXT)")
            db.execute("CREATE VIRTUAL TABLE words USING fts4(w, s, e, notindexed=s, notindexed=e, tokenize=unicode61)")
            setMeta("language", language)
            setMeta("audio_seconds", "0.0")
        }
    }

    fun setMeta(k: String, v: String) = db.execute("INSERT OR REPLACE INTO meta VALUES(?, ?)", listOf(k, v))

    fun wordCount(): Int = db.query("SELECT COUNT(*) FROM words") { it.int(0) }.first()

    /** End time (ms) of the last stored word, or 0 for an empty index. */
    fun lastEndMs(): Long =
        db.query("SELECT e FROM words WHERE docid = (SELECT MAX(docid) FROM words)") { it.long(0) }.firstOrNull() ?: 0L

    /** Appends [words] in one transaction. A word like "x-y" splits into two with the same times. Returns rows added. */
    fun append(words: List<TranscriptWord>): Int {
        var added = 0
        db.transaction {
            var pos = wordCount()
            for (tw in words) for (piece in Text.words(tw.w)) {
                db.execute("INSERT INTO words(docid, w, s, e) VALUES(?, ?, ?, ?)", listOf(pos++, piece, tw.s, tw.e))
                added++
            }
        }
        return added
    }

    override fun close() = db.close()
}

/** SQLite word index: FTS4 table whose docid is the word position, plus a small meta table. */
class WordIndex(private val db: SqlDb) : AutoCloseable {
    val language: String
    val audioSeconds: Double
    val wordCount: Int

    init {
        var lang = "en"
        var audio = 0.0
        db.query("SELECT k, v FROM meta") { it.string(0) to it.string(1) }.forEach { (k, v) ->
            when (k) {
                "language" -> lang = v
                "audio_seconds" -> audio = v.toDouble()
            }
        }
        wordCount = db.query("SELECT COUNT(*) FROM words") { it.int(0) }.first()
        language = lang
        audioSeconds = audio
    }

    /** Word hits for a prefix query: (position, start ms). */
    fun prefixHits(prefix: String, limit: Int = 5000): List<Pair<Int, Long>> {
        if (prefix.isEmpty() || !prefix.all { it.isLetterOrDigit() }) return emptyList()
        return db.query("SELECT docid, s FROM words WHERE w MATCH ? LIMIT ?", listOf("$prefix*", limit)) {
            it.int(0) to it.long(1)
        }
    }

    /** Words with positions in [from, to], clamped to the index. */
    fun range(from: Int, to: Int): List<IndexedWord> {
        val lo = maxOf(0, from)
        val hi = minOf(wordCount - 1, to)
        if (hi < lo) return emptyList()
        return db.query("SELECT docid, w, s, e FROM words WHERE docid BETWEEN ? AND ? ORDER BY docid", listOf(lo, hi)) {
            IndexedWord(it.int(0), it.string(1), it.long(2), it.long(3))
        }
    }

    private fun startOf(pos: Int): Long = range(pos, pos).first().s

    /** Position of the last word starting at or before [ms] (0 if before the first word). */
    fun positionAt(ms: Long): Int {
        if (wordCount == 0) return 0
        var lo = 0
        var hi = wordCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (startOf(mid) <= ms) lo = mid else hi = mid - 1
        }
        return lo
    }

    override fun close() = db.close()

    companion object {
        /** Builds an index at [path] (":memory:" for tests). An existing file is replaced. */
        fun build(t: Transcript, path: String = ":memory:"): WordIndex {
            if (path != ":memory:") java.io.File(path).delete()
            val db = JdbcSqlDb(path)
            val w = WordIndexWriter(db, t.language)
            w.setMeta("audio_seconds", t.audioSeconds.toString())
            w.append(t.words)
            return WordIndex(db)
        }

        fun open(path: String): WordIndex {
            require(java.io.File(path).exists()) { "no such index: $path" }
            return WordIndex(JdbcSqlDb(path))
        }
    }
}
