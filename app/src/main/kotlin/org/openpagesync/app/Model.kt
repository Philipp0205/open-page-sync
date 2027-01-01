package org.openpagesync.app

/** Book language; picks the vosk model. */
enum class Language(val code: String, val label: String, val modelName: String) {
    EN("en", "English", "vosk-model-small-en-us-0.15"),
    DE("de", "German", "vosk-model-small-de-0.15");

    val modelUrl: String get() = "https://alphacephei.com/vosk/models/$modelName.zip"

    companion object {
        /** German device locale -> German, anything else -> English. [localeLanguage] is e.g. "de" or "de-AT". */
        fun defaultFor(localeLanguage: String?): Language =
            if (localeLanguage != null && localeLanguage.lowercase().substringBefore('-').substringBefore('_') == "de") DE else EN

        fun fromCode(code: String?): Language = entries.firstOrNull { it.code == code } ?: EN
    }
}

enum class TranscriptionStatus { NOT_STARTED, WAITING_FOR_MODEL, TRANSCRIBING, PAUSED, DONE, FAILED }

data class BookFile(val uri: String, val name: String, val durationMs: Long)

data class Book(
    val id: String,
    val title: String,
    val language: Language,
    val files: List<BookFile>,
    val status: TranscriptionStatus = TranscriptionStatus.NOT_STARTED,
    /** Absolute book time (ms) transcribed so far. */
    val processedMs: Long = 0,
    /** Checkpoint: file being transcribed and position inside it. The word index is the source of truth on resume. */
    val fileIndex: Int = 0,
    val positionInFileMs: Long = 0,
    /** Model download progress while waiting for the model, 0..100. */
    val modelPercent: Int = 0,
    val failReason: String? = null,
    /** The uri the user picked (file or folder); its persisted read grant is released on delete. */
    val sourceUri: String = "",
    /** Optional number of pages of the paper book, for the "about page N of M" estimate. */
    val pageCount: Int? = null,
    /** Built-in player: where listening stopped, as absolute book time. */
    val resumePositionMs: Long = 0L,
    /** Built-in player: playback speed for this book. */
    val playbackSpeed: Float = 1f,
) {
    val totalMs: Long get() = files.sumOf { it.durationMs }

    /** 0..1 */
    val progress: Float
        get() = if (status == TranscriptionStatus.DONE) 1f
        else if (totalMs <= 0) 0f else (processedMs.toDouble() / totalMs).coerceIn(0.0, 1.0).toFloat()

    val percent: Int get() = (progress * 100).toInt()

    val statusLabel: String
        get() = when (status) {
            TranscriptionStatus.NOT_STARTED -> "Not started"
            TranscriptionStatus.WAITING_FOR_MODEL ->
                if (modelPercent in 1..99) "Waiting for model ($modelPercent%)" else "Waiting for model"
            TranscriptionStatus.TRANSCRIBING -> "Transcribing $percent%"
            TranscriptionStatus.PAUSED -> "Paused at $percent%"
            TranscriptionStatus.DONE -> "Done"
            TranscriptionStatus.FAILED -> "Failed: ${failReason ?: "unknown error"}"
        }
}
