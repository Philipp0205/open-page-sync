package org.openpagesync.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Transcribes one book as a foreground work item. WorkManager keeps it alive in the background and restarts it
 * after the process is killed; the transcriber then continues from the last stored word.
 */
class TranscribeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val repo = LibraryRepository.get(context)
    private val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val notificationId get() = (inputData.getString(KEY_BOOK) ?: "").hashCode()

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_BOOK) ?: return Result.failure()
        val book = repo.get(id) ?: return Result.failure()
        ensureChannel()
        setForeground(foregroundInfo(book.title, 0, indeterminate = true))

        return try {
            withContext(Dispatchers.IO) {
                val alive = currentCoroutineContext()
                val stop = { !alive.isActive }
                repo.update(id, change = { it.copy(status = TranscriptionStatus.WAITING_FOR_MODEL, modelPercent = 0, failReason = null) })

                val modelDir = ModelManager(applicationContext).ensure(book.language, stop) { p ->
                    repo.update(id, persist = false, only = { it.status == TranscriptionStatus.WAITING_FOR_MODEL }, change = { it.copy(modelPercent = p) })
                    notify(book.title, p, indeterminate = false, text = "Downloading ${book.language.label} model")
                }

                repo.update(id, change = { it.copy(status = TranscriptionStatus.TRANSCRIBING) })
                val finished = Transcriber(applicationContext, repo).run(id, modelDir, stop) { b ->
                    notify(b.title, b.percent, indeterminate = false, text = "Transcribing ${b.percent}%")
                }
                if (finished) {
                    repo.update(id, change = { it.copy(status = TranscriptionStatus.DONE, processedMs = it.totalMs) })
                    Result.success()
                } else {
                    repo.update(id, only = { it.status == TranscriptionStatus.TRANSCRIBING }, change = { it.copy(status = TranscriptionStatus.PAUSED) })
                    Result.success()
                }
            }
        } catch (e: CancellationException) {
            // paused or deleted by the user: keep what is stored, mark paused unless the book is gone
            repo.update(id, only = { it.status != TranscriptionStatus.DONE }, change = { it.copy(status = TranscriptionStatus.PAUSED) })
            throw e
        } catch (e: InterruptedException) {
            repo.update(id, change = { it.copy(status = TranscriptionStatus.PAUSED) })
            Result.success()
        } catch (e: Throwable) {
            repo.update(id, change = { it.copy(status = TranscriptionStatus.FAILED, failReason = shortReason(e)) })
            Result.failure()
        }
    }

    private fun shortReason(e: Throwable): String {
        val m = e.message?.lineSequence()?.firstOrNull()?.trim().orEmpty()
        return (if (m.isNotEmpty()) m else e.javaClass.simpleName).take(80)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "Transcription", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun build(title: String, percent: Int, indeterminate: Boolean, text: String): Notification =
        NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, indeterminate)
            .build()

    private fun foregroundInfo(title: String, percent: Int, indeterminate: Boolean): ForegroundInfo {
        val n = build(title, percent, indeterminate, "Preparing")
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(notificationId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, n)
        }
    }

    private fun notify(title: String, percent: Int, indeterminate: Boolean, text: String) {
        try {
            notifications.notify(notificationId, build(title, percent, indeterminate, text))
        } catch (_: SecurityException) {
        }
    }

    companion object {
        const val KEY_BOOK = "book"
        private const val CHANNEL = "transcription"
        private fun workName(bookId: String) = "transcribe-$bookId"

        /** Starts or resumes transcription. One run per book; a second start replaces nothing that is running. */
        fun start(context: Context, bookId: String) {
            val req = OneTimeWorkRequestBuilder<TranscribeWorker>()
                .setInputData(workDataOf(KEY_BOOK to bookId))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(workName(bookId), ExistingWorkPolicy.KEEP, req)
        }

        fun stop(context: Context, bookId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(bookId))
        }
    }
}
