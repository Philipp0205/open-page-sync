package org.openpagesync.app

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Tesseract language codes we download, and where their data lives. Nothing else is ever fetched or written. */
object TessLanguages {
    val ALLOWED: Set<String> = setOf("eng", "deu")

    fun forBook(language: Language): String = when (language) {
        Language.EN -> "eng"
        Language.DE -> "deu"
    }

    fun url(lang: String): String = "https://github.com/tesseract-ocr/tessdata_fast/raw/main/$lang.traineddata"

    /**
     * Where [lang]'s traineddata goes: <dataPath>/tessdata/<lang>.traineddata (tesseract wants exactly this layout).
     * Null for any language not on the allowlist, and for any name that would resolve outside the tessdata folder.
     */
    fun trainedData(dataPath: File, lang: String): File? {
        if (lang !in ALLOWED) return null
        return safeZipTarget(File(dataPath, "tessdata"), "$lang.traineddata")
    }
}

/** Downloads the traineddata for a book's language on first use. This and the vosk model are the app's only network use. */
class TessDataManager(context: Context) {
    /** the folder that contains tessdata/ (what TessBaseAPI.init wants). */
    val dataPath: File = context.filesDir

    fun isPresent(lang: String): Boolean = trainedData(lang)?.let { it.isFile && it.length() >= MIN_BYTES } ?: false

    private fun trainedData(lang: String): File? = TessLanguages.trainedData(dataPath, lang)

    /** Downloads if missing, into a .part file that is renamed once complete. [onProgress] gets 0..100. */
    fun ensure(lang: String, shouldStop: () -> Boolean = { false }, onProgress: (Int) -> Unit = {}) {
        val target = trainedData(lang) ?: throw IllegalArgumentException("unsupported OCR language: $lang")
        if (isPresent(lang)) return
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        val conn = URL(TessLanguages.url(lang)).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            check(conn.responseCode == 200) { "download server answered ${conn.responseCode}" }
            val total = conn.contentLengthLong
            var done = 0L
            var last = -1
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (shouldStop()) throw InterruptedException("stopped")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 99 / total).toInt()
                            if (p != last) { last = p; onProgress(p) }
                        }
                    }
                }
            }
            check(part.length() >= MIN_BYTES) { "downloaded OCR data is incomplete" }
            check(part.renameTo(target)) { "cannot move OCR data into place" }
            onProgress(100)
        } finally {
            conn.disconnect()
            part.delete()
        }
    }

    private companion object {
        const val MIN_BYTES = 100_000L
    }
}
