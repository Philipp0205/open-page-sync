package org.openpagesync.app

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.util.UUID

/** Turns a picked file or folder (storage access framework) into a [Book]. */
object Importer {
    private val audioExtensions = setOf("m4b", "m4a", "mp3", "aac", "ogg", "opus", "flac", "wav")

    fun import(context: Context, uri: Uri, isFolder: Boolean, language: Language): Book {
        val resolver = context.contentResolver
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val docs: List<DocumentFile>
        val title: String
        if (isFolder) {
            val dir = DocumentFile.fromTreeUri(context, uri) ?: error("cannot open folder")
            title = dir.name ?: "Audiobook"
            docs = dir.listFiles()
                .filter { it.isFile && (it.name ?: "").substringAfterLast('.', "").lowercase() in audioExtensions }
                .sortedWith { a, b -> NaturalSort.compare(a.name ?: "", b.name ?: "") }
        } else {
            val doc = DocumentFile.fromSingleUri(context, uri) ?: error("cannot open file")
            title = (doc.name ?: "Audiobook").substringBeforeLast('.')
            docs = listOf(doc)
        }
        require(docs.isNotEmpty()) { "no audio files found" }

        val files = docs.map { d ->
            BookFile(d.uri.toString(), d.name ?: "", durationMs(context, d.uri))
        }
        return Book(id = UUID.randomUUID().toString(), title = title, language = language, files = files, sourceUri = uri.toString())
    }

    private fun durationMs(context: Context, uri: Uri): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: error("unreadable audio file")
        } finally {
            r.release()
        }
    }

    /** Releases the persisted grant of the book's picked uri unless another book shares it. */
    fun releasePermission(context: Context, book: Book, others: List<Book>) {
        if (book.sourceUri.isEmpty() || others.any { it.sourceUri == book.sourceUri }) return
        try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(book.sourceUri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
    }
}
