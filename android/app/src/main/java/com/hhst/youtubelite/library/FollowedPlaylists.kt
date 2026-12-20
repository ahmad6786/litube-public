package com.hhst.youtubelite.library

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hhst.youtubelite.data.media.ContentRepositories
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.downloader.core.DownloadConfig
import com.hhst.youtubelite.downloader.core.DownloadCoordinator
import com.hhst.youtubelite.downloader.core.DownloadFilter
import com.hhst.youtubelite.downloader.core.DownloadPrefs
import com.hhst.youtubelite.downloader.core.DownloadRequest
import com.hhst.youtubelite.downloader.data.DownloadRepository
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.subscriptions.additions.AutoDownloadStore
import com.hhst.youtubelite.subscriptions.additions.WatchedStore
import org.koin.core.context.GlobalContext
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Follow a playlist (mod.20 item 10): save a channel's playlist and
 * follow it as it updates, WITHOUT subscribing to the channel.
 * A followed playlist opens through the existing playlist-loading
 * path (PlaylistActivity -> PlaylistViewModel -> repository), so its
 * videos refresh every time it is opened. The optional auto-download
 * of its new videos runs in [FollowedPlaylistAutoDownloadWorker].
 */

/** One followed playlist: id + title + channel name + channel id. */
data class FollowedPlaylist(
    val id: String,
    val title: String,
    val channelName: String,
    val channelId: String,
)

/**
 * Followed playlists store. A plain SharedPreferences file
 * ("subs_followed_playlists"), one line per playlist —
 * "id\u001ftitle\u001fchannelName\u001fchannelId" — the same encoding
 * the subscribed-channel directory uses in ExtensionManager. The
 * channel id may be blank: the playlist screen does not always know
 * it (the loaded page summary carries none), and everything still
 * works — per-channel download quality just falls back to the global
 * default for that playlist.
 */
class FollowedPlaylistStore(context: Context) {
    private val prefs = context.getSharedPreferences("subs_followed_playlists", Context.MODE_PRIVATE)

    fun all(): List<FollowedPlaylist> =
        prefs.getString(KEY, "").orEmpty()
            .lineSequence()
            .mapNotNull { line ->
                val parts = line.split('\u001f')
                if (parts.size != 4) null
                else FollowedPlaylist(parts[0], parts[1], parts[2], parts[3])
            }
            .filter { it.id.isNotEmpty() }
            .toList()

    fun isFollowed(playlistId: String): Boolean = all().any { it.id == playlistId }

    fun follow(playlist: FollowedPlaylist) {
        if (playlist.id.isBlank()) return
        val clean = playlist.copy(
            title = playlist.title.trim().replace('\n', ' ').replace('\u001f', ' '),
            channelName = playlist.channelName.trim().replace('\n', ' ').replace('\u001f', ' '),
            channelId = playlist.channelId.trim(),
        )
        val next = (all().filter { it.id != clean.id } + clean).take(MAX_FOLLOWED)
        save(next)
    }

    fun unfollow(playlistId: String) {
        save(all().filter { it.id != playlistId })
    }

    private fun save(playlists: List<FollowedPlaylist>) {
        val encoded = playlists.joinToString("\n") { "${it.id}\u001f${it.title}\u001f${it.channelName}\u001f${it.channelId}" }
        prefs.edit().putString(KEY, encoded).apply()
    }

    companion object {
        private const val KEY = "followed_playlists"
        private const val MAX_FOLLOWED = 100
    }
}

/**
 * Auto-download for followed playlists (mod.20 item 10, opt-in via
 * [PreferenceKeys.SUBS_FOLLOWED_PLAYLIST_AUTODOWNLOAD_ENABLED],
 * default off): a daily background job that fetches each followed
 * playlist's current videos and enqueues the new ones.
 *
 * It reuses the mod.16 auto-download rules exactly: the same skip
 * rules (live videos, watched videos via WatchedStore, videos already
 * downloaded/queued via DownloadRepository, videos already tried via
 * the SAME AutoDownloadStore — so a video tried through a channel is
 * not retried through a playlist and vice versa), the same cap (20
 * per run), the same enqueue path (DownloadCoordinator with the
 * user's default config, so the engine resolves streams and applies
 * the download settings when its own worker runs), and the mod.18
 * per-channel download quality when the playlist's channel has one
 * set. Only successfully queued videos are marked attempted, like
 * the nightly job — a failed enqueue is retried the next day.
 *
 * Two playlist quirks, both documented where they bite:
 * - Playlist entries carry no live flag and no channel id. A live
 *   stream shows duration "LIVE" (the same signal
 *   parseDurationSeconds treats as unparsable), so it is skipped on
 *   that; the channel id comes from the stored follow instead.
 * - No sign-in gate: a followed playlist can be public, and the
 *   repository returns null on failure, so a failed read is skipped,
 *   not retried — the next daily run picks it up again.
 *
 * Like the scheduled-backup worker, dependencies resolve from Koin
 * at run time ([GlobalContext]) and the only constructor arguments
 * are (Context, WorkerParameters), so no factory or manifest change
 * is needed. Wiring (integration step, same pattern as the mod.17
 * nightly job): call [FollowedPlaylistAutoDownloadScheduler.apply]
 * from the toggle's onToggle in SettingsActivity and from
 * App.onCreate, reading
 * [PreferenceKeys.SUBS_FOLLOWED_PLAYLIST_AUTODOWNLOAD_ENABLED].
 */
class FollowedPlaylistAutoDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val manager = runCatching { koin.get<ExtensionManager>() }.getOrNull() ?: return Result.success()
        if (!manager.isEnabled(PreferenceKeys.SUBS_FOLLOWED_PLAYLIST_AUTODOWNLOAD_ENABLED)) return Result.success()
        val followed = FollowedPlaylistStore(applicationContext).all()
        if (followed.isEmpty()) return Result.success()
        val coordinator = runCatching { koin.get<DownloadCoordinator>() }.getOrNull() ?: return Result.success()
        val downloadPrefs = runCatching { koin.get<DownloadPrefs>() }.getOrNull() ?: return Result.success()
        val downloadRepository = runCatching { koin.get<DownloadRepository>() }.getOrNull() ?: return Result.success()
        val contentRepositories = runCatching { koin.get<ContentRepositories>() }.getOrNull() ?: return Result.success()
        val watchedStore = WatchedStore(applicationContext)
        val autoDownloadStore = AutoDownloadStore(applicationContext)
        val attempted = autoDownloadStore.attemptedIds().toSet()
        val watched = watchedStore.watchedIds()
        val baseConfig = runCatching { downloadPrefs.lastConfig() }.getOrElse { DownloadConfig() }
        var queued = 0
        for (playlist in followed) {
            if (queued >= MAX_PER_RUN) break
            val page = runCatching { contentRepositories.playlist.playlist(playlist.id) }
                .onFailure {
                    AppLog.event(AppLog.Category.EXTENSION, "followed_playlist_auto_download_failed",
                        mapOf("playlist_id" to playlist.id), it)
                }.getOrNull() ?: continue
            // Per-channel download quality (mod.18): the playlist's
            // channel id comes from the stored follow; blank falls
            // back to the user's default config. Only while the
            // per-channel-quality toggle is on.
            val channelQuality = if (manager.isEnabled(PreferenceKeys.SUBS_CHANNEL_QUALITY_ENABLED))
                manager.subsDownloadQualityFor(playlist.channelId) else ""
            val config = if (channelQuality.isEmpty()) baseConfig
            else baseConfig.copy(videoQuality = channelQuality, videoItagHint = null)
            val candidates = page.entries
                .filter { !it.duration.trim().equals("LIVE", ignoreCase = true) }
                .filter { it.videoId.isNotBlank() && it.videoId !in watched && it.videoId !in attempted }
                .distinctBy { it.videoId }
                .take(MAX_PER_RUN - queued)
            if (candidates.isEmpty()) continue
            val existing = runCatching {
                downloadRepository.transact {
                    candidates.mapNotNull { video ->
                        downloads(DownloadFilter(videoId = video.videoId))
                            .firstOrNull()?.task?.videoId
                    }.toSet()
                }
            }.getOrElse { emptySet() }
            for (entry in candidates.filter { it.videoId !in existing }) {
                val ok = runCatching {
                    coordinator.enqueue(
                        DownloadRequest(videoId = entry.videoId, title = entry.title,
                            author = entry.channel.ifBlank { playlist.channelName },
                            thumbnailUrl = entry.artwork, config = config),
                        UUID.randomUUID().toString())
                }.isSuccess
                if (ok) {
                    queued++
                    autoDownloadStore.markAttempted(listOf(entry.videoId))
                }
            }
        }
        if (queued > 0) {
            AppLog.event(AppLog.Category.EXTENSION, "followed_playlist_auto_download_queued",
                mapOf("queued" to queued))
        }
        return Result.success()
    }

    companion object {
        /** Auto-download (mod.16): most videos enqueued in one run. */
        private const val MAX_PER_RUN = 20
    }
}

/** Scheduling for followed-playlist auto-download (mod.20 item 10). */
object FollowedPlaylistAutoDownloadScheduler {
    const val UNIQUE_WORK_NAME = "subs_followed_playlist_auto_download"

    /** (Re)apply the schedule from the toggle: on schedules it, off cancels it. */
    fun apply(context: Context, enabled: Boolean) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            // Any network: the fetch is one small page per playlist,
            // and the actual bytes are gated by the download engine's
            // own settings (quality, Wi-Fi-only) when its worker runs.
            val request = PeriodicWorkRequestBuilder<FollowedPlaylistAutoDownloadWorker>(24, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build())
                .build()
            wm.enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
