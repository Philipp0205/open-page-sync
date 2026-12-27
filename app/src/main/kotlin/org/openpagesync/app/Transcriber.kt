package org.openpagesync.app

import android.content.Context
import android.net.Uri
import org.openpagesync.matcher.WordIndexWriter
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/** Decodes a book, recognizes it with vosk and stores the words in the book's index. Resumable. */
class Transcriber(
    private val context: Context,
    private val repo: LibraryRepository,
) {
    /**
     * Runs until the book is finished or [shouldStop] turns true (then progress up to the last stored word is kept).
     * Returns true when the whole book is done.
     */
    fun run(bookId: String, modelDir: File, shouldStop: () -> Boolean, onProgress: (Book) -> Unit): Boolean {
        val book = repo.get(bookId) ?: return false
        val writer = WordIndexWriter(AndroidSqlDb(repo.indexFile(bookId)), book.language.code)
        Model(modelDir.absolutePath).use { model ->
            writer.use { w ->
                val plan = ResumePlan.compute(book.files.map { it.durationMs }, w.lastEndMs())
                var skipBefore = plan.skipBeforeMs
                var offset = plan.fileOffsetMs
                var lastReport = 0L
                for (idx in plan.fileIndex until book.files.size) {
                    if (shouldStop()) return false
                    val file = book.files[idx]
                    val seek = if (idx == plan.fileIndex) plan.seekMs else 0L
                    val fileOffset = offset
                    transcribeFile(file, seek, fileOffset, skipBefore, model, w, shouldStop) { absMs ->
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 1000) {
                            lastReport = now
                            val updated = checkpoint(bookId, idx, absMs - fileOffset, absMs)
                            if (updated != null) onProgress(updated)
                        }
                    }
                    if (shouldStop()) {
                        checkpoint(bookId, idx, maxOf(0L, w.lastEndMs() - fileOffset), w.lastEndMs())
                        return false
                    }
                    skipBefore = 0 // later files start after everything stored
                    offset += file.durationMs
                    checkpoint(bookId, minOf(idx + 1, book.files.size - 1), 0, offset)
                }
                w.setMeta("audio_seconds", (book.totalMs / 1000.0).toString())
                return true
            }
        }
    }

    private fun checkpoint(bookId: String, fileIndex: Int, positionInFile: Long, processedMs: Long): Book? {
        var result: Book? = null
        repo.update(
            bookId,
            only = { it.status == TranscriptionStatus.TRANSCRIBING },
            change = { b ->
                b.copy(fileIndex = fileIndex, positionInFileMs = positionInFile, processedMs = processedMs).also { result = it }
            },
        )
        return result
    }

    private fun transcribeFile(
        file: BookFile,
        seekMs: Long,
        fileOffsetMs: Long,
        skipBeforeMs: Long,
        model: Model,
        writer: WordIndexWriter,
        shouldStop: () -> Boolean,
        onTime: (Long) -> Unit,
    ) {
        var recognizer: Recognizer? = null
        var resampler: CumulativeResampler? = null
        var timeBase = fileOffsetMs + seekMs

        fun store(json: String) {
            val words = ResumePlan.dropStored(VoskJson.words(json, timeBase), skipBeforeMs)
            if (words.isNotEmpty()) writer.append(words)
        }

        try {
            AudioDecoder.decode(
                context, Uri.parse(file.uri), seekMs, shouldStop,
                onStart = { info -> timeBase = fileOffsetMs + info.startMs },
                onChunk = { pcm, count, rate ->
                    val rs = resampler ?: CumulativeResampler(rate).also { resampler = it }
                    val rec = recognizer ?: Recognizer(model, 16000f).also { it.setWords(true); recognizer = it }
                    val out = rs.process(pcm, count)
                    if (out.isNotEmpty() && rec.acceptWaveForm(out, out.size)) store(rec.result)
                    onTime(timeBase + rs.totalTarget * 1000 / 16000)
                },
            )
            if (!shouldStop()) recognizer?.let { store(it.finalResult) }
        } finally {
            recognizer?.close()
        }
    }
}
