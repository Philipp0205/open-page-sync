package org.openpagesync.app

/** A place in a book as (file, position inside that file). */
data class FilePosition(val fileIndex: Int, val positionMs: Long)

/** Pure mapping between absolute book time and the playlist of a book's files. */
object Playlist {
    const val SKIP_MS = 30_000L
    val SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    /** Book time clamped to [0, total]. */
    fun clamp(book: Book, bookMs: Long): Long = bookMs.coerceIn(0L, book.totalMs.coerceAtLeast(0L))

    /** The file that holds [bookMs] and the position in it. Times past the end map to the end of the last file. */
    fun locate(book: Book, bookMs: Long): FilePosition {
        if (book.files.isEmpty()) return FilePosition(0, 0)
        val t = clamp(book, bookMs)
        val starts = BookTime.starts(book)
        var idx = starts.indexOfLast { it <= t }.coerceAtLeast(0)
        // zero-length files never hold a position; move on to the next real one
        while (idx < book.files.lastIndex && book.files[idx].durationMs <= 0 && starts[idx] <= t) idx++
        return FilePosition(idx, (t - starts[idx]).coerceIn(0L, book.files[idx].durationMs.coerceAtLeast(0L)))
    }

    /** Absolute book time of a position in a file. Out of range indices and positions are clamped. */
    fun bookMs(book: Book, fileIndex: Int, positionMs: Long): Long {
        if (book.files.isEmpty()) return 0
        val i = fileIndex.coerceIn(0, book.files.lastIndex)
        val pos = positionMs.coerceIn(0L, book.files[i].durationMs.coerceAtLeast(0L))
        return BookTime.starts(book)[i] + pos
    }

    /** Book time after skipping [deltaMs] (negative goes back), clamped to the book; crosses file boundaries. */
    fun skip(book: Book, bookMs: Long, deltaMs: Long): Long = clamp(book, bookMs + deltaMs)

    fun skipForward(book: Book, bookMs: Long): FilePosition = locate(book, skip(book, bookMs, SKIP_MS))

    fun skipBack(book: Book, bookMs: Long): FilePosition = locate(book, skip(book, bookMs, -SKIP_MS))

    fun elapsed(book: Book, bookMs: Long): Long = clamp(book, bookMs)

    fun remaining(book: Book, bookMs: Long): Long = book.totalMs - clamp(book, bookMs)

    /** "-1:02:03" */
    fun remainingLabel(book: Book, bookMs: Long): String = "-" + Format.clock(remaining(book, bookMs))

    /** The next speed in [SPEEDS] that is closest to [speed]; values outside the range snap to the ends. */
    fun nearestSpeed(speed: Float): Float = SPEEDS.minBy { kotlin.math.abs(it - speed) }

    fun speedLabel(speed: Float): String =
        (if (speed == speed.toInt().toFloat()) "${speed.toInt()}.0" else speed.toString().trimEnd('0')) + "x"
}

/** Resume state updates for a book; the library stores the result. */
object Resume {
    /** The book with its resume position set to [bookMs] (clamped). */
    fun withPosition(book: Book, bookMs: Long): Book = book.copy(resumePositionMs = Playlist.clamp(book, bookMs))

    fun withSpeed(book: Book, speed: Float): Book = book.copy(playbackSpeed = Playlist.nearestSpeed(speed))

    /** Where to start when opening the book: the saved position, or the start once the book was finished. */
    fun startPosition(book: Book): FilePosition {
        val atEnd = book.totalMs > 0 && book.resumePositionMs >= book.totalMs
        return Playlist.locate(book, if (atEnd) 0 else book.resumePositionMs)
    }
}
