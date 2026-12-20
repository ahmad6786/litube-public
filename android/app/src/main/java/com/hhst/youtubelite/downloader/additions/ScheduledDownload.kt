package com.hhst.youtubelite.downloader.additions

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.hhst.youtubelite.downloader.core.DownloadCoordinator
import com.hhst.youtubelite.downloader.core.DownloadTarget
import java.util.concurrent.TimeUnit

/**
 * mod.62, suggestion 10: start a download at a time Ahmad chooses,
 * with the app in the background or closed. The download itself is
 * paused first (nothing moves, nothing is lost), then WorkManager
 * holds a one-time request until the chosen time AND the chosen
 * network condition (Wi-Fi only, or any network) both hold — if the
 * network is not there at the time, WorkManager simply waits instead
 * of starting on mobile data. When it fires, the worker resumes the
 * download through the same coordinator path as the resume button,
 * so the transfer itself is the expedited foreground work of mod.61.
 */
object ScheduledDownloadScheduler {
    const val KEY_TASK_ID = "scheduled_task_id"
    private const val UNIQUE_PREFIX = "scheduled-download-"

    fun uniqueName(taskId: String): String = UNIQUE_PREFIX + taskId

    /** (Re)schedule [taskId] for [triggerAtMs]; replaces any earlier schedule. */
    fun schedule(context: Context, taskId: String, triggerAtMs: Long, wifiOnly: Boolean) {
        val delayMs = (triggerAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<ScheduledDownloadWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(
                        if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
                    )
                    .build(),
            )
            .setInputData(workDataOf(KEY_TASK_ID to taskId))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueName(taskId),
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancel(context: Context, taskId: String) {
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(uniqueName(taskId)) }
    }
}

class ScheduledDownloadWorker(
    context: Context,
    params: WorkerParameters,
    private val coordinator: DownloadCoordinator,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(ScheduledDownloadScheduler.KEY_TASK_ID)
            ?: return Result.failure()
        // Clear the schedule note first: whatever happens next, this
        // download is no longer "waiting for its time" in the list.
        DownloadExtrasStore.updateMeta(applicationContext, taskId) {
            it.copy(scheduledAtMs = 0L)
        }
        // Resume is a no-op for a download that already finished, was
        // deleted to the trash, or was started by hand meanwhile.
        return runCatching {
            coordinator.resume(DownloadTarget.Task(taskId))
            Result.success()
        }.getOrElse { Result.retry() }
    }
}
