package org.openpagesync.app

import org.openpagesync.matcher.MatchResult
import org.openpagesync.matcher.OcrPage
import org.openpagesync.matcher.PageFilter

/** One place in the audiobook that the page may be at. [bookMs] is absolute book time. */
data class Candidate(val bookMs: Long, val score: Double, val snippet: String)

object PageMatching {
    const val MAX_CANDIDATES = 8
    private const val SNIPPET_WORDS = 14

    /** OCR page -> the text the matcher gets: page filter on (side notes, header, page number), then plain text. */
    fun queryText(page: OcrPage): String = PageFilter.text(PageFilter.filter(page))

    /** Best score first, earlier time first on ties, one entry per start time, at most [MAX_CANDIDATES]. */
    fun candidates(results: List<MatchResult>): List<Candidate> =
        results.map { Candidate(it.startMs, it.score, shortSnippet(it.snippet)) }
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.bookMs })
            .distinctBy { it.bookMs }
            .take(MAX_CANDIDATES)

    fun shortSnippet(snippet: String): String {
        val words = snippet.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return if (words.size <= SNIPPET_WORDS) words.joinToString(" ") else words.take(SNIPPET_WORDS).joinToString(" ") + " \u2026"
    }
}

/** What the sync screens know about the player right now. */
sealed interface PlayerView {
    data object NoAccess : PlayerView
    data object NoSession : PlayerView
    data class Pick(val sessions: List<PlayerSession>) : PlayerView
    data class Active(val session: PlayerSession, val position: BookPosition, val matchedBook: Boolean) : PlayerView
    /** The built-in player has this book loaded (playing or paused). */
    data class BuiltIn(val bookMs: Long, val playing: Boolean, val fileName: String) : PlayerView
    /** The built-in player is selected but has another book, or none, loaded. */
    data object BuiltInIdle : PlayerView
}

object PlayerViews {
    /** [pickedKey] is the session the user chose from a list earlier, if it is still active. */
    fun resolve(book: Book, hasAccess: Boolean, sessions: List<PlayerSession>, pickedKey: String?): PlayerView {
        if (!hasAccess) return PlayerView.NoAccess
        val picked = sessions.firstOrNull { it.key == pickedKey }
        if (picked != null) return PlayerView.Active(picked, BookTime.toBookPosition(book, picked), SessionSelection.matches(book, picked))
        return when (val c = SessionSelection.choose(book, sessions)) {
            SessionChoice.NoSession -> PlayerView.NoSession
            is SessionChoice.Pick -> PlayerView.Pick(c.sessions)
            is SessionChoice.Chosen -> PlayerView.Active(c.session, BookTime.toBookPosition(book, c.session), c.matchedBook)
        }
    }
}
