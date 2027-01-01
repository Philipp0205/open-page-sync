package org.openpagesync.app

import org.openpagesync.matcher.Json
import java.io.File

/** Library persistence as one json file; no android imports. */
object LibraryJson {
    fun write(books: List<Book>): String = Json.write(mapOf("version" to 1, "books" to books.map(::toMap)))

    fun read(json: String): List<Book> {
        val m = Json.parse(json) as? Map<*, *> ?: return emptyList()
        return (m["books"] as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.let(::fromMap) }
    }

    private fun toMap(b: Book): Map<String, Any?> = mapOf(
        "id" to b.id,
        "title" to b.title,
        "language" to b.language.code,
        "files" to b.files.map { mapOf("uri" to it.uri, "name" to it.name, "durationMs" to it.durationMs) },
        "status" to b.status.name,
        "processedMs" to b.processedMs,
        "fileIndex" to b.fileIndex,
        "positionInFileMs" to b.positionInFileMs,
        "modelPercent" to b.modelPercent,
        "failReason" to b.failReason,
        "sourceUri" to b.sourceUri,
        "pageCount" to b.pageCount,
        "resumePositionMs" to b.resumePositionMs,
        "playbackSpeed" to b.playbackSpeed.toDouble(),
    )

    private fun fromMap(m: Map<*, *>): Book? {
        val id = m["id"] as? String ?: return null
        val files = (m["files"] as? List<*>).orEmpty().mapNotNull {
            val f = it as? Map<*, *> ?: return@mapNotNull null
            BookFile(f["uri"] as? String ?: return@mapNotNull null, f["name"] as? String ?: "", (f["durationMs"] as? Number)?.toLong() ?: 0L)
        }
        return Book(
            id = id,
            title = m["title"] as? String ?: id,
            language = Language.fromCode(m["language"] as? String),
            files = files,
            status = TranscriptionStatus.entries.firstOrNull { it.name == m["status"] } ?: TranscriptionStatus.NOT_STARTED,
            processedMs = (m["processedMs"] as? Number)?.toLong() ?: 0L,
            fileIndex = (m["fileIndex"] as? Number)?.toInt() ?: 0,
            positionInFileMs = (m["positionInFileMs"] as? Number)?.toLong() ?: 0L,
            modelPercent = (m["modelPercent"] as? Number)?.toInt() ?: 0,
            failReason = m["failReason"] as? String,
            sourceUri = m["sourceUri"] as? String ?: "",
            pageCount = (m["pageCount"] as? Number)?.toInt()?.takeIf { it > 0 },
            resumePositionMs = ((m["resumePositionMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L),
            playbackSpeed = (m["playbackSpeed"] as? Number)?.toFloat()?.takeIf { it in 0.25f..4f } ?: 1f,
        )
    }
}

/** Zip entry path guard: returns the target file inside [dir], or null if the entry would escape it (zip slip). */
fun safeZipTarget(dir: File, entryName: String): File? {
    val root = dir.canonicalFile
    val target = File(root, entryName).canonicalFile
    return if (target.path == root.path || target.path.startsWith(root.path + File.separator)) target else null
}
