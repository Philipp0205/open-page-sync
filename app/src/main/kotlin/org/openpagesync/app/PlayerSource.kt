package org.openpagesync.app

/** What the built-in player is doing right now. Positions are absolute book time. */
data class PlaybackSnapshot(
    val bookId: String,
    val bookMs: Long,
    val playing: Boolean,
    val speed: Float = 1f,
    val fileIndex: Int = 0,
    val fileName: String = "",
)

/** The built-in player position (or its absence) for one book; the synthetic counterpart of [PlayerView.Active]. */
val PlayerView.bookMs: Long?
    get() = when (this) {
        is PlayerView.Active -> position.bookMs
        is PlayerView.BuiltIn -> bookMs
        else -> null
    }

/**
 * Where the audio is played: the player built into this app, or another player reached through its media session.
 * Only [External] ever touches notification access.
 */
sealed interface PlayerSource {
    /** What is known about the player for [book] right now. */
    fun view(book: Book): PlayerView

    /** Seeks to [bookMs] and returns the message to show. Only ever called from an explicit tap. */
    fun jump(book: Book, view: PlayerView, bookMs: Long): String

    /** The player of this app. Needs no special access. */
    class BuiltIn(
        private val snapshot: () -> PlaybackSnapshot?,
        private val seek: (Book, Long) -> Unit,
    ) : PlayerSource {
        override fun view(book: Book): PlayerView {
            val s = snapshot()?.takeIf { it.bookId == book.id } ?: return PlayerView.BuiltInIdle
            return PlayerView.BuiltIn(Playlist.clamp(book, s.bookMs), s.playing, s.fileName)
        }

        override fun jump(book: Book, view: PlayerView, bookMs: Long): String {
            seek(book, Playlist.clamp(book, bookMs))
            return "Jumped to ${Format.clock(bookMs)}"
        }
    }

    /** Another player app, through media sessions. Reading them requires notification access. */
    class External(
        private val access: PlayerAccess,
        private val pickedKey: () -> String?,
    ) : PlayerSource {
        override fun view(book: Book): PlayerView {
            val has = access.hasAccess()
            val sessions = if (has) access.activeSessions() else emptyList()
            return PlayerViews.resolve(book, has, sessions, pickedKey())
        }

        override fun jump(book: Book, view: PlayerView, bookMs: Long): String {
            val active = view as? PlayerView.Active ?: return "No player to jump."
            return when (val target = BookTime.seekTarget(book, active.position, bookMs)) {
                is SeekTarget.OtherChapter ->
                    "That passage is in chapter ${target.chapterIndex + 1} (${target.name}). Open that file in your player first, then tap again."
                is SeekTarget.Seek ->
                    if (access.seekTo(active.session.key, target.positionMs)) "Jumped to ${Format.clock(bookMs)}"
                    else "Could not reach the player. Is it still open?"
            }
        }
    }

    companion object {
        /** The built-in player unless the user explicitly chose "Use another player". */
        fun select(useExternal: Boolean, builtIn: BuiltIn, external: () -> External): PlayerSource =
            if (useExternal) external() else builtIn
    }
}
