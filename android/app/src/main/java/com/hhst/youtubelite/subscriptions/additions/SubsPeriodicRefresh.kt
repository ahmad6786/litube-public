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
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.home.domain.FeedItem
import com.hhst.youtubelite.subscriptions.data.SubscriptionsFilter
import com.hhst.youtubelite.subscriptions.domain.SubscribedChannel
import org.koin.core.context.GlobalContext
import java.util.concurrent.TimeUnit

/**
 * Periodic background refresh (mod.20 item 2): the Subscriptions feed
 * is checked every few hours on Wi-Fi even when the app is closed, so
 * the mod.18 new-video notifications actually arrive instead of only
 * appearing on the next app open.
 *
 * It reuses the existing feed-refresh path: the same channel-video
 * fetch the Subscriptions ViewModel uses (SubscriptionsRepository
 * .channelSubscriptions, per opted-in channel, with the mod.10
 * window-boundary stop) and the SAME notification path — the mod.18
 * SubsNewVideoNotifier, with its seen-ids record — so a video can
 * still only ever notify once. No second notification path exists.
 *
 * Only channels opted into new-video notifications are fetched (that
 * is the whole point of the run); a failed channel read is skipped,
 * not retried — the next run picks it up again. The worker does
 * nothing when the periodic-refresh toggle is off, when the
 * new-video-notify master toggle is off, when no channel opted in,
 * or when signed out. Hidden, blocked and auto-blocked videos never
 * notify — they are already out of the feed. It never downloads
 * anything (that is the nightly auto-download job's role) and it
 * deliberately does NOT write the feed cache: a partial page (only
 * the notify channels' first pages) must never overwrite the full
 * cached feed the screen paints on open.
 *
 * The constructor takes only (Context, WorkerParameters) and the
 * dependencies are resolved from Koin inside doWork: the custom
 * WorkerFactory (KoinDownloadWorkerFactory) returns null for workers
 * it does not know, and WorkManager (2.10) then falls back to its
 * default reflection factory, so no factory edit is needed for this
 * worker to run. (The integration step may still add an explicit
 * factory case for it, the way the nightly worker has one.)
 */
class SubsPeriodicRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val manager = runCatching { koin.get<ExtensionManager>() }.getOrNull() ?: return Result.success()
        if (!manager.isEnabled(PreferenceKeys.SUBS_PERIODIC_REFRESH_ENABLED)) return Result.success()
        if (!manager.isEnabled(PreferenceKeys.SUBS_NEW_VIDEO_NOTIFY_ENABLED)) return Result.success()
        val notifyChannels = manager.subsNotifyChannels()
        if (notifyChannels.isEmpty()) return Result.success()
        if (!MediaSession.signedIn()) return Result.success()
        val repositories = runCatching { koin.get<ContentRepositories>() }.getOrNull() ?: return Result.success()
        val watched = WatchedStore(applicationContext).watchedIds()
        val hidden = HiddenVideosStore(applicationContext).hiddenIds()
        val blockerOn = manager.isEnabled(PreferenceKeys.SUBS_BLOCKER_ENABLED)
        val blocker = SubsBlockerStore(applicationContext)
        val blocked = if (blockerOn) blocker.blockedChannelIds() else emptySet()
        val keywords = if (blockerOn) blocker.keywords() else emptyList()
        val minViews = if (blockerOn) blocker.minViews() else 0
        val language = if (blockerOn) blocker.language() else ""
        val directory = manager.subsChannelDirectory().toMap()
        val windowEnabled = manager.isEnabled(PreferenceKeys.SUBS_WINDOW_ENABLED)
        val repository = repositories.subscriptions
        val items = mutableListOf<FeedItem.Video>()
        for (channelId in notifyChannels) {
            val channel = SubscribedChannel(channelId, directory[channelId].orEmpty(), "", "")
            val windowDays = if (windowEnabled) manager.effectiveSubsWindowDays(channelId) else 0
            var continuation: String? = null
            var pages = 0
            while (pages < MAX_PAGES_PER_CHANNEL) {
                val page = runCatching {
                    repository.channelSubscriptions(channel, SubscriptionsFilter.All, continuation)
                }.onFailure {
                    AppLog.event(AppLog.Category.EXTENSION, "periodic_refresh_page_failed",
                        mapOf("channel_id" to channelId), it)
                }.getOrNull() ?: break
                pages++
                items += page.items
                // Window boundary (mod.10, same rule as the Load-all
                // chain): the feed is newest-first, so once a whole page
                // holds no video inside the window, later pages are older
                // still — stop paging this channel.
                val crossedWindowEnd = windowDays > 0 && page.items.isNotEmpty() &&
                    page.items.none { withinWindow(it, windowDays) }
                if (page.nextKey == null || crossedWindowEnd) break
                continuation = page.nextKey
            }
        }
        val candidates = items.filter { it.id !in hidden && it.channelId !in blocked &&
            !isAutoBlocked(it, keywords, minViews, language) }
        SubsNewVideoNotifier(applicationContext).checkAndNotify(candidates, notifyChannels, watched)
        return Result.success()
    }

    companion object {
        /** Pages fetched per channel per run, so one run cannot page forever. */
        private const val MAX_PAGES_PER_CHANNEL = 2
    }
}

/**
 * Periodic-refresh scheduling (mod.20 item 2): one periodic
 * WorkManager job, unique by name so re-applying it is a no-op. Every
 * 4 hours on Wi-Fi (UNMETERED); no charging requirement — the point
 * is that notifications arrive during the day, not only at night.
 * The toggle applies the schedule at once (SettingsActivity onToggle)
 * and App.onCreate re-applies it from the stored toggle, like the
 * nightly job; SubscriptionsActivity.onCreate re-applies it as well.
 */
object SubsPeriodicRefreshScheduler {
    const val UNIQUE_WORK_NAME = "subs_periodic_refresh"

    /** (Re)apply the schedule from the toggle: on schedules it, off cancels it. */
    fun apply(context: Context, enabled: Boolean) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<SubsPeriodicRefreshWorker>(4, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .build())
                .build()
            wm.enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
