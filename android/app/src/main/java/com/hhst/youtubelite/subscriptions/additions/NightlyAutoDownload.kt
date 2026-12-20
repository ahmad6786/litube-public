package com.hhst.youtubelite.subscriptions.additions

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hhst.youtubelite.data.media.ContentRepositories
import com.hhst.youtubelite.data.media.MediaSession
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.downloader.core.DownloadConfig
import com.hhst.youtubelite.downloader.core.DownloadCoordinator
import com.hhst.youtubelite.downloader.core.DownloadFilter
import com.hhst.youtubelite.downloader.core.DownloadPrefs
import com.hhst.youtubelite.downloader.core.DownloadRequest
import com.hhst.youtubelite.downloader.data.DownloadRepository
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.subscriptions.data.SubscriptionsFilter
import com.hhst.youtubelite.subscriptions.domain.SubscribedChannel
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Nightly auto-download (mod.17): the same auto-download as the
 * foreground feed refresh (mod.16), but as a scheduled background job
 * that runs at night, only on Wi-Fi and only while charging.
 *
 * It reuses the mod.16 rules exactly: the opted-in channels
 * (subs_auto_download_channels), the same channel-video fetch path the
 * Subscriptions ViewModel uses (SubscriptionsRepository
 * .channelSubscriptions, per channel), the same skip rules (live,
 * watched, already downloaded/queued, already tried via
 * AutoDownloadStore) and the same cap (20 videos per run). Enqueueing
 * only records the task — the download engine resolves the streams and
 * applies the user's own download settings (quality, Wi-Fi-only) when
 * its worker runs, so nothing here fetches video data itself.
 *
 * A failed channel read is skipped, not retried: the next nightly run
 * picks it up again. The worker never fails the whole run for one
 * channel, and it does nothing at all when signed out, when the master
 * auto-download toggle is off, or when no channel opted in.
 */
class NightlyAutoDownloadWorker(
    context: Context,
    params: WorkerParameters,
    private val extensionManager: ExtensionManager,
    private val coordinator: DownloadCoordinator,
    private val downloadPrefs: DownloadPrefs,
    private val downloadRepository: DownloadRepository,
    private val contentRepositories: ContentRepositories,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!extensionManager.isEnabled(PreferenceKeys.SUBS_NIGHTLY_DOWNLOAD_ENABLED)) return Result.success()
        if (!extensionManager.isEnabled(PreferenceKeys.SUBS_AUTO_DOWNLOAD_ENABLED)) return Result.success()
        runAutoDownloadOnce(applicationContext, extensionManager, coordinator,
            downloadPrefs, downloadRepository, contentRepositories, "nightly_auto_download")
        return Result.success()
    }

    companion object {
        /** Auto-download (mod.16): most videos enqueued in one run. */
        internal const val MAX_AUTO_DOWNLOAD_PER_RUN = 20
        /** Pages fetched per channel per run, so one night cannot page forever. */
        internal const val MAX_PAGES_PER_CHANNEL = 3
    }
}

/**
 * The shared auto-download run (mod.16 rules): opted-in channels,
 * unwatched, not live, inside the window, not already downloaded or
 * tried, capped per run, per-channel quality honoured. Used by the
 * nightly job above and by the app-open check (order #2 feature 18);
 * each caller applies its own toggle/network gates first. Returns
 * how many videos were queued.
 */
internal suspend fun runAutoDownloadOnce(
    context: Context,
    extensionManager: ExtensionManager,
    coordinator: DownloadCoordinator,
    downloadPrefs: DownloadPrefs,
    downloadRepository: DownloadRepository,
    contentRepositories: ContentRepositories,
    logTag: String,
): Int {
        val channelIds = extensionManager.subsAutoDownloadChannels()
        if (channelIds.isEmpty()) return 0
        if (!MediaSession.signedIn()) return 0
        val autoDownloadStore = AutoDownloadStore(context)
        val watchedStore = WatchedStore(context)
        val repository = contentRepositories.subscriptions
        val directory = extensionManager.subsChannelDirectory().toMap()
        val windowEnabled = extensionManager.isEnabled(PreferenceKeys.SUBS_WINDOW_ENABLED)
        val attempted = autoDownloadStore.attemptedIds().toSet()
        val watched = watchedStore.watchedIds()
        val baseConfig = runCatching { downloadPrefs.lastConfig() }.getOrElse { DownloadConfig() }
        var queued = 0
        for (channelId in channelIds) {
            if (queued >= NightlyAutoDownloadWorker.MAX_AUTO_DOWNLOAD_PER_RUN) break
            val channel = SubscribedChannel(channelId, directory[channelId].orEmpty(), "", "")
            val windowDays = if (windowEnabled) extensionManager.effectiveSubsWindowDays(channelId) else 0
            // Per-channel download quality (mod.18): a channel with its
            // own quality set downloads at that quality; the rest use
            // the user's default config, exactly as before. Only while
            // the per-channel-quality toggle is on.
            val channelQuality = if (extensionManager.isEnabled(PreferenceKeys.SUBS_CHANNEL_QUALITY_ENABLED))
                extensionManager.subsDownloadQualityFor(channelId) else ""
            val config = if (channelQuality.isEmpty()) baseConfig
            else baseConfig.copy(videoQuality = channelQuality, videoItagHint = null)
            var continuation: String? = null
            var pages = 0
            while (queued < NightlyAutoDownloadWorker.MAX_AUTO_DOWNLOAD_PER_RUN && pages < NightlyAutoDownloadWorker.MAX_PAGES_PER_CHANNEL) {
                val page = runCatching {
                    repository.channelSubscriptions(channel, SubscriptionsFilter.All, continuation)
                }.onFailure {
                    AppLog.event(AppLog.Category.EXTENSION, logTag + "_page_failed",
                        mapOf("channel_id" to channelId), it)
                }.getOrNull() ?: break
                pages++
                val candidates = page.items
                    .filter { !it.live && it.id !in watched && it.id !in attempted }
                    .filter { windowDays <= 0 || withinWindow(it, windowDays) }
                    .distinctBy { it.id }
                    .take(NightlyAutoDownloadWorker.MAX_AUTO_DOWNLOAD_PER_RUN - queued)
                // Window boundary (mod.10, same rule as the Load-all
                // chain): the feed is newest-first, so once a whole page
                // holds no video inside the window, later pages are older
                // still — stop paging this channel.
                val crossedWindowEnd = windowDays > 0 && page.items.isNotEmpty() &&
                    page.items.none { withinWindow(it, windowDays) }
                if (candidates.isNotEmpty()) {
                    val existing = runCatching {
                        downloadRepository.transact {
                            candidates.mapNotNull { video ->
                                downloads(DownloadFilter(videoId = video.id))
                                    .firstOrNull()?.task?.videoId
                            }.toSet()
                        }
                    }.getOrElse { emptySet() }
                    for (video in candidates.filter { it.id !in existing }) {
                        val ok = runCatching {
                            coordinator.enqueue(
                                DownloadRequest(videoId = video.id, title = video.title,
                                    author = video.author, thumbnailUrl = video.artwork,
                                    // mod.55: carry the avatar the feed already
                                    // has, so the logo is known from day one.
                                    avatarUrl = video.avatar, config = config),
                                UUID.randomUUID().toString())
                        }.isSuccess
                        if (ok) {
                            queued++
                            autoDownloadStore.markAttempted(listOf(video.id))
                        }
                    }
                }
                if (page.nextKey == null || crossedWindowEnd) break
                continuation = page.nextKey
            }
        }
        if (queued > 0) {
            AppLog.event(AppLog.Category.EXTENSION, logTag + "_queued", mapOf("queued" to queued))
        }
        return queued
}

/**
 * Nightly auto-download scheduling (mod.17): one periodic WorkManager
 * job, unique by name so re-applying it is a no-op. First run at the
 * next 03:00 local time, then every 24 hours; the constraints (Wi-Fi
 * only + charging) are what make it a night job — WorkManager holds it
 * until both hold.
 */
object NightlyAutoDownloadScheduler {
    const val UNIQUE_WORK_NAME = "subs_nightly_auto_download"

    /** (Re)apply the schedule from the toggle: on schedules it, off cancels it. */
    fun apply(context: Context, enabled: Boolean) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<NightlyAutoDownloadWorker>(24, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresCharging(true)
                        .build())
                .setInitialDelay(delayUntilNextNight(), TimeUnit.MILLISECONDS)
                .build()
            wm.enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }

    /** Millis until 03:00 local time (tonight, or tomorrow if past it). */
    private fun delayUntilNextNight(): Long {
        val now = Calendar.getInstance()
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 3)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now.timeInMillis) add(Calendar.DAY_OF_YEAR, 1)
        }
        return (next.timeInMillis - now.timeInMillis).coerceAtLeast(0L)
    }
}
