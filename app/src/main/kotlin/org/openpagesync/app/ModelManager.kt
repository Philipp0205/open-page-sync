package org.openpagesync.app

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Downloads and unpacks vosk models on first use. This download is the app's only network use. */
class ModelManager(context: Context) {
    private val modelsDir = File(context.filesDir, "models")
    private val cacheDir = context.cacheDir

    fun modelDir(language: Language): File = File(modelsDir, language.modelName)

    fun isPresent(language: Language): Boolean = File(modelDir(language), COMPLETE_MARKER).exists()

    /**
     * Returns the model directory, downloading it first if needed. [onProgress] gets 0..100 (download, then
     * unpacking reported as 100). Checks [shouldStop] between buffers and throws [InterruptedException] if set.
     */
    fun ensure(language: Language, shouldStop: () -> Boolean, onProgress: (Int) -> Unit): File {
        val dir = modelDir(language)
        if (isPresent(language)) return dir

        modelsDir.mkdirs()
        val zip = File(cacheDir, "${language.modelName}.zip.part")
        download(language.modelUrl, zip, shouldStop, onProgress)

        val staging = File(modelsDir, ".staging-${language.modelName}")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            unzip(zip, staging, shouldStop)
            // the archive holds one top-level folder named like the model
            val inner = File(staging, language.modelName).takeIf { it.isDirectory } ?: staging
            dir.deleteRecursively()
            check(inner.renameTo(dir)) { "cannot move model into place" }
            File(dir, COMPLETE_MARKER).writeText("ok")
        } finally {
            staging.deleteRecursively()
            zip.delete()
        }
        onProgress(100)
        return dir
    }

    private fun download(url: String, target: File, shouldStop: () -> Boolean, onProgress: (Int) -> Unit) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            check(conn.responseCode == 200) { "model server answered ${conn.responseCode}" }
            val total = conn.contentLengthLong
            var done = 0L
            var lastPercent = -1
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (shouldStop()) throw InterruptedException("stopped")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 99 / total).toInt()
                            if (p != lastPercent) { lastPercent = p; onProgress(p) }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun unzip(zip: File, into: File, shouldStop: () -> Boolean) {
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val entry = zin.nextEntry ?: break
                val target = safeZipTarget(into, entry.name) ?: throw SecurityException("bad path in model archive: ${entry.name}")
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out ->
                        while (true) {
                            if (shouldStop()) throw InterruptedException("stopped")
                            val n = zin.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val COMPLETE_MARKER = ".complete"
    }
}
