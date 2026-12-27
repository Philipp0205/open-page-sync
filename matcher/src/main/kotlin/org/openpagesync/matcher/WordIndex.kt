package org.openpagesync.matcher

import java.sql.Connection
import java.sql.DriverManager

data class IndexedWord(val pos: Int, val w: String, val s: Long, val e: Long)

/** SQLite word index: FTS4 table whose docid is the word position, plus a small meta table. */
class WordIndex private constructor(private val conn: Connection) : AutoCloseable {
    val language: String
    val audioSeconds: Double
    val wordCount: Int

    init {
        var lang = "en"
        var audio = 0.0
        conn.createStatement().use { st ->
            st.executeQuery("SELECT k, v FROM meta").use { rs ->
                while (rs.next()) when (rs.getString(1)) {
                    "language" -> lang = rs.getString(2)
                    "audio_seconds" -> audio = rs.getString(2).toDouble()
                }
            }
            st.executeQuery("SELECT COUNT(*) FROM words").use { rs -> rs.next(); wordCount = rs.getInt(1) }
        }
        language = lang
        audioSeconds = audio
    }

    /** Word hits for a prefix query: (position, start ms). */
    fun prefixHits(prefix: String, limit: Int = 5000): List<Pair<Int, Long>> {
        if (prefix.isEmpty() || !prefix.all { it.isLetterOrDigit() }) return emptyList()
        val out = ArrayList<Pair<Int, Long>>()
        conn.prepareStatement("SELECT docid, s FROM words WHERE w MATCH ? LIMIT ?").use { ps ->
            ps.setString(1, "$prefix*")
            ps.setInt(2, limit)
            ps.executeQuery().use { rs -> while (rs.next()) out.add(rs.getInt(1) to rs.getLong(2)) }
        }
        return out
    }

    /** Words with positions in [from, to], clamped to the index. */
    fun range(from: Int, to: Int): List<IndexedWord> {
        val lo = maxOf(0, from)
        val hi = minOf(wordCount - 1, to)
        if (hi < lo) return emptyList()
        val out = ArrayList<IndexedWord>(hi - lo + 1)
        conn.prepareStatement("SELECT docid, w, s, e FROM words WHERE docid BETWEEN ? AND ? ORDER BY docid").use { ps ->
            ps.setInt(1, lo); ps.setInt(2, hi)
            ps.executeQuery().use { rs -> while (rs.next()) out.add(IndexedWord(rs.getInt(1), rs.getString(2), rs.getLong(3), rs.getLong(4))) }
        }
        return out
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

    override fun close() = conn.close()

    companion object {
        /** Builds an index at [path] (":memory:" for tests). An existing file is replaced. */
        fun build(t: Transcript, path: String = ":memory:"): WordIndex {
            if (path != ":memory:") java.io.File(path).delete()
            val conn = DriverManager.getConnection("jdbc:sqlite:$path")
            conn.createStatement().use { st ->
                st.execute("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT)")
                st.execute("CREATE VIRTUAL TABLE words USING fts4(w, s, e, notindexed=s, notindexed=e, tokenize=unicode61)")
            }
            conn.autoCommit = false
            conn.prepareStatement("INSERT INTO meta VALUES(?, ?)").use { ps ->
                ps.setString(1, "language"); ps.setString(2, t.language); ps.executeUpdate()
                ps.setString(1, "audio_seconds"); ps.setString(2, t.audioSeconds.toString()); ps.executeUpdate()
            }
            conn.prepareStatement("INSERT INTO words(docid, w, s, e) VALUES(?, ?, ?, ?)").use { ps ->
                var pos = 0
                for (tw in t.words) {
                    for (piece in Text.words(tw.w)) { // normally one; "x-y" splits into two with the same times
                        ps.setInt(1, pos++); ps.setString(2, piece); ps.setLong(3, tw.s); ps.setLong(4, tw.e)
                        ps.addBatch()
                    }
                }
                ps.executeBatch()
            }
            conn.commit()
            conn.autoCommit = true
            return WordIndex(conn)
        }

        fun open(path: String): WordIndex {
            require(java.io.File(path).exists()) { "no such index: $path" }
            return WordIndex(DriverManager.getConnection("jdbc:sqlite:$path"))
        }
    }
}
