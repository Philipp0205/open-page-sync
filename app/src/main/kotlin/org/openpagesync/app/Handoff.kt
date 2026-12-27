package org.openpagesync.app

/** One active media session of some player app, as far as we can read it. Positions are extrapolated to "now". */
data class PlayerSession(
    val key: String,
    val packageName: String,
    val title: String?,
    val album: String?,
    val artist: String?,
    val durationMs: Long?,
    val positionMs: Long,
    val playing: Boolean,
)

/** Access to the user's audio player. The real one is [MediaSessionPlayerAccess]; tests use fakes. */
interface PlayerAccess {
    /** Whether notification listener access is granted (needed to read sessions). */
    fun hasAccess(): Boolean

    /** Active sessions with positions as of now. Empty without access. */
    fun activeSessions(): List<PlayerSession>

    /** Seeks the session to [positionMs] (relative to its current item). Only ever called from an explicit tap. */
    fun seekTo(key: String, positionMs: Long): Boolean
}

object PlayerPositions {
    /**
     * Position as of [nowElapsedMs]: while playing, the reported [positionMs] advances at [speed] since
     * [updateElapsedMs] (both on the elapsed-realtime clock). Clamped to [0, duration] when the duration is known.
     */
    fun extrapolate(
        positionMs: Long, updateElapsedMs: Long, nowElapsedMs: Long, speed: Float, playing: Boolean, durationMs: Long?,
    ): Long {
        var p = positionMs
        if (playing && updateElapsedMs > 0 && nowElapsedMs > updateElapsedMs) {
            p += ((nowElapsedMs - updateElapsedMs) * speed).toLong()
        }
        if (durationMs != null && durationMs > 0) p = p.coerceAtMost(durationMs)
        return p.coerceAtLeast(0)
    }
}

sealed interface SessionChoice {
    data object NoSession : SessionChoice
    data class Chosen(val session: PlayerSession, val matchedBook: Boolean) : SessionChoice
    /** Several sessions and no single match: the user picks. */
    data class Pick(val sessions: List<PlayerSession>) : SessionChoice
}

object SessionSelection {
    private fun norm(s: String?): String = org.openpagesync.matcher.Text.normalize(s.orEmpty())

    private fun nameKeys(book: Book): List<String> =
        (listOf(book.title) + book.files.map { it.name.substringBeforeLast('.') }).map(::norm).filter { it.length >= 3 }

    /** A session matches when its title or album contains, or is contained in, the book title or a file name. */
    fun matches(book: Book, s: PlayerSession): Boolean {
        val keys = nameKeys(book)
        return listOf(s.title, s.album).map(::norm).filter { it.length >= 3 }
            .any { t -> keys.any { k -> t.contains(k) || k.contains(t) } }
    }

    fun choose(book: Book, sessions: List<PlayerSession>): SessionChoice {
        if (sessions.isEmpty()) return SessionChoice.NoSession
        val matching = sessions.filter { matches(book, it) }
        return when {
            matching.size == 1 -> SessionChoice.Chosen(matching[0], matchedBook = true)
            matching.size > 1 -> SessionChoice.Pick(matching)
            sessions.size == 1 -> SessionChoice.Chosen(sessions[0], matchedBook = false)
            else -> SessionChoice.Pick(sessions)
        }
    }
}

/** How a player position was turned into book time. */
enum class Assumption {
    /** single-file book: the position is the book time. */
    SINGLE_FILE,
    /** the player's duration is the whole book's: the position is the book time. */
    WHOLE_BOOK_DURATION,
    /** the session's title/album identified a chapter file: position + the chapter's start. */
    CHAPTER_FROM_METADATA,
    /** several files and no chapter identified: the position is taken as absolute book time (may be wrong). */
    ASSUMED_ABSOLUTE,
}

data class BookPosition(val bookMs: Long, val assumption: Assumption, val chapterIndex: Int?)

sealed interface SeekTarget {
    /** seek the player to this position (relative to its current item). */
    data class Seek(val positionMs: Long) : SeekTarget
    /** the passage is in another chapter file than the one playing; the player has to open that file first. */
    data class OtherChapter(val chapterIndex: Int, val name: String) : SeekTarget
}

object BookTime {
    private val chapterNumber = Regex("(?i)(?:chapter|kapitel|kap|track|part|teil|ch|cd|disc)\\.?\\s*0*(\\d+)")
    private val leadingNumber = Regex("^\\s*0*(\\d+)(?!\\d)")

    fun starts(book: Book): List<Long> {
        var acc = 0L
        return book.files.map { val s = acc; acc += it.durationMs; s }
    }

    /** Index of the chapter file that title/album identify, or null. File names win over numbers. */
    fun identifyChapter(book: Book, title: String?, album: String?): Int? {
        val texts = listOfNotNull(title, album).filter { it.isNotBlank() }
        val names = book.files.map { org.openpagesync.matcher.Text.normalize(it.name.substringBeforeLast('.')) }
        for (t in texts) {
            val n = org.openpagesync.matcher.Text.normalize(t)
            if (n.length < 3) continue
            val hits = names.indices.filter { names[it].length >= 3 && (names[it] == n || n.contains(names[it]) || names[it].contains(n)) }
            if (hits.size == 1) return hits[0]
        }
        for (t in texts) {
            val num = (chapterNumber.find(t) ?: leadingNumber.find(t))?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (num in 1..book.files.size) return num - 1
        }
        return null
    }

    fun toBookPosition(book: Book, session: PlayerSession): BookPosition {
        val pos = session.positionMs
        if (book.files.size <= 1) return BookPosition(pos, Assumption.SINGLE_FILE, if (book.files.isEmpty()) null else 0)
        val total = book.totalMs
        val dur = session.durationMs
        if (dur != null && total > 0 && kotlin.math.abs(dur - total) <= maxOf(2_000L, total / 50)) {
            return BookPosition(pos, Assumption.WHOLE_BOOK_DURATION, null)
        }
        val idx = identifyChapter(book, session.title, session.album)
        if (idx != null) return BookPosition(starts(book)[idx] + pos, Assumption.CHAPTER_FROM_METADATA, idx)
        return BookPosition(pos, Assumption.ASSUMED_ABSOLUTE, null)
    }

    /** Where to seek the player so it plays book time [targetBookMs], given how its position was mapped. */
    fun seekTarget(book: Book, mapped: BookPosition, targetBookMs: Long): SeekTarget {
        val idx = mapped.chapterIndex
        if (mapped.assumption != Assumption.CHAPTER_FROM_METADATA || idx == null) return SeekTarget.Seek(targetBookMs.coerceAtLeast(0))
        val starts = starts(book)
        val target = starts.indexOfLast { it <= targetBookMs }.coerceAtLeast(0)
        return if (target == idx) SeekTarget.Seek((targetBookMs - starts[idx]).coerceAtLeast(0))
        else SeekTarget.OtherChapter(target, book.files[target].name)
    }
}

object Format {
    /** h:mm:ss */
    fun clock(ms: Long): String {
        val s = (ms.coerceAtLeast(0)) / 1000
        return String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
    }

    private fun span(ms: Long): String {
        val s = (ms / 1000)
        val m = s / 60
        val h = m / 60
        return when {
            h > 0 -> "$h h ${m % 60} min"
            m > 0 -> "$m min ${s % 60} s"
            else -> "$s s"
        }
    }

    /** Signed difference page minus audio, in ms. Positive: the page is ahead of the audio. */
    fun delta(pageMs: Long, audioMs: Long): Long = pageMs - audioMs

    /** "page is 12 min 30 s ahead of the audio", "page is 40 s behind the audio" or "audio is at the page". */
    fun deltaText(pageMs: Long, audioMs: Long): String {
        val d = delta(pageMs, audioMs)
        return when {
            kotlin.math.abs(d) < 1000 -> "audio is at the page"
            d > 0 -> "page is ${span(d)} ahead of the audio"
            else -> "page is ${span(-d)} behind the audio"
        }
    }
}
