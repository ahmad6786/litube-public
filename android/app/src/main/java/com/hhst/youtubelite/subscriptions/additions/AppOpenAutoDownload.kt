package com.hhst.youtubelite.subscriptions.additions

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hhst.youtubelite.core.NetPolicy
import com.hhst.youtubelite.data.media.ContentRepositories
import com.hhst.youtubelite.downloader.core.DownloadCoordinator
import com.hhst.youtubelite.downloader.core.DownloadPrefs
import com.hhst.youtubelite.downloader.data.DownloadRepository
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import org.koin.core.context.GlobalContext

/**
 * Auto-download new videos on app open (Atlas order #2 feature 18).
 *
 * Opt-in, OFF by default, with its own network policy (Wi-Fi only /
 * Wi-Fi + mobile data / never). On every process start (App.onCreate)
 * a one-time unique work request is enqueued; WorkManager holds it
 * until the policy's network constraint holds, and KEEP policy means
 * a still-pending check is never duplicated. The run itself is the
 * shared mod.16 auto-download ([runAutoDownloadOnce]): same opted-in
 * channels, same skip rules and cap as the feed/nightly paths, so a
 * video can never be queued twice by two triggers. This toggle is
 * its own opt-in and does not require the master auto-download
 * toggle; it uses the same channel set.
 *
 * Constructor takes only (Context, WorkerParameters) and resolves
 * dependencies from Koin inside doWork, like SubsPeriodicRefreshWorker,
 * so the custom WorkerFactory needs no new case.
 */
class AppOpenAutoDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val manager = runCatching { koin.get<ExtensionManager>() }.getOrNull()
            ?: return Result.success()
        if (!manager.isEnabled(PreferenceKeys.APP_OPEN_AUTODOWNLOAD_ENABLED)) {
            return Result.success()
        }
        // Re-check the policy at run time: the network may have
        // changed since the constraint was satisfied.
        if (!NetPolicy.allows(applicationContext, manager.appOpenAutoDownloadNetwork())) {
            return Result.success()
        }
        val coordinator = runCatching { koin.get<DownloadCoordinator>() }.getOrNull()
            ?: return Result.success()
        val downloadPrefs = runCatching { koin.get<DownloadPrefs>() }.getOrNull()
            ?: return Result.success()
        val downloadRepository = runCatching { koin.get<DownloadRepository>() }.getOrNull()
            ?: return Result.success()
        val repositories = runCatching { koin.get<ContentRepositories>() }.getOrNull()
            ?: return Result.success()
        runAutoDownloadOnce(applicationContext, manager, coordinator, downloadPrefs,
            downloadRepository, repositories, "app_open_auto_download")
        return Result.success()
    }
}

object AppOpenAutoDownloadScheduler {
    const val UNIQUE_WORK_NAME = "app_open_auto_download"

    /**
     * Enqueue the app-open check. Called from App.onCreate on every
     * process start; does nothing while the toggle is off or the
     * policy is "never". The network constraint mirrors the policy,
     * so on Wi-Fi-only the check waits for Wi-Fi instead of failing.
     */
    fun enqueueOnAppOpen(context: Context, manager: ExtensionManager) {
        runCatching {
            if (!manager.isEnabled(PreferenceKeys.APP_OPEN_AUTODOWNLOAD_ENABLED)) return
            val networkType = when (manager.appOpenAutoDownloadNetwork()) {
                NetPolicy.WIFI_ONLY -> NetworkType.UNMETERED
                NetPolicy.WIFI_AND_DATA -> NetworkType.CONNECTED
                else -> return // NEVER
            }
            val request = OneTimeWorkRequestBuilder<AppOpenAutoDownloadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(networkType)
                        .build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
