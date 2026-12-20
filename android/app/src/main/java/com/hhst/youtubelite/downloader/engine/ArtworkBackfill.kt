package com.hhst.youtubelite.downloader.engine

import android.content.Context
import com.hhst.youtubelite.core.YoutubeThumbnail
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.downloader.core.DownloadPhase
import com.hhst.youtubelite.downloader.core.DownloadTask
import com.hhst.youtubelite.downloader.data.DownloadRepository
import com.hhst.youtubelite.downloader.io.NetworkMonitor
import com.hhst.youtubelite.extension.normalizeChannelName
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * mod.48: one pass over the downloads that are already finished, so their
 * thumbnail and their channel logo end up on disk the way a fresh download's
 * do. The completion hook only runs while a download finishes, so every row
 * that was already there had nothing pinned - which is why only the videos he
 * had played showed a picture.
 *
 * mod.54: runs on every cold start (no once-only flag - the flag was set
 * even when some pictures had failed, so those were never retried), on any
 * connection including mobile data; saved pictures are a file-exists check.
 *
 * mod.56: channels run in parallel with a small bound, channels whose
 * logo is still missing go first, and every channel persists its index
 * entry the moment its logo lands. The old sequential pass was cut in
 * half whenever Ahmad killed the app from recents, and restarted from
 * the top next cold start, so each start advanced only a little and
 * logos appeared (or vanished) a few at a time. Now a killed pass
 * resumes in effect: saved channels are instant skips, missing ones
 * are first in line, and the screen is notified per logo saved
 * (YoutubeThumbnail.logoVersion) so it updates in the same session.
 * The pass also starts with the one-time full legacy-cache migration,
 * so nothing a row renders lives in cacheDir any more.
 */
class ArtworkBackfill(
    @Suppress("UNUSED_PARAMETER") context: Context,
    private val repository: DownloadRepository,
    private val network: NetworkMonitor,
    /** The channel logo for a row that was written before the avatar was
     *  stored on the download itself (rows from before mod.47). */
    private val avatarFor: (String?) -> String? = { null },
    /** mod.50: record the name -> logo pair, so the Downloads header (which
     *  only knows the channel name) can find a logo even when the subscription
     *  directory came back without one. */
    private val rememberAvatar: (String, String) -> Unit = { _, _ -> },
    /** mod.55: resolves a logo URL for a downloaded channel that has
     *  none stored anywhere (see ChannelLogoResolver). */
    private val logoResolver: ChannelLogoResolver? = null,
    /** mod.59: Ahmad's automatic-download switches. Off stops only this
     *  automatic pass; the manual long-press and the save button never
     *  consult them, and saved files are never deleted. */
    private val autoThumbsEnabled: () -> Boolean = { true },
    private val autoLogosEnabled: () -> Boolean = { true },
) {
    /**
     * @param force the Settings action: run now, on whatever connection is
     *  there, and run again even if the automatic pass already happened.
     */
    suspend fun runOnce(force: Boolean = false): Int = withContext(Dispatchers.IO) {
        // mod.56: sweep the old cacheDir artwork into app data first,
        // before anything resolves or renders from it. After this,
        // Android clear-cache cannot hide a saved logo/thumbnail.
        runCatching { YoutubeThumbnail.migrateLegacyArtwork() }
        // Saving needs a connection (any connection - mobile data is
        // fine, these are a few KB); warming the memory cache from files
        // already in app data does not, and runs offline too so the
        // Downloads list shows its pictures the moment it opens.
        val online = network.current() != com.hhst.youtubelite.downloader.io.NetworkKind.NONE
        val finished = runCatching {
            repository.transact {
                allTasks().filter { it.phase == DownloadPhase.COMPLETE && !it.removed }
            }
        }.getOrDefault(emptyList())
        val saved = AtomicInteger(0)

        // mod.58: thumbnails first, missing ones first, before any
        // channel-logo resolution. The pass used to walk channels in
        // missing-LOGO order and pin each channel's thumbnails inside
        // its lane, so a freshly downloaded video in a channel whose
        // logo was already saved (the normal case after mod.57) sat at
        // the very back of the queue behind slow logo-resolution
        // network work; killing the app seconds after opening cut the
        // pass before it ever reached that video, and its thumbnail
        // vanished offline. Pinning is a file-exists check for saved
        // rows and one small fetch for missing ones, so this sweep is
        // fast and a killed pass still leaves the newest rows pinned.
        // mod.59: one by-id thumbnail file per finished video, missing
        // ones first, downloaded directly (see
        // YoutubeThumbnail.ensureThumbnailForVideo). The old sweep
        // treated the stored URL and the built URL as two targets in
        // parallel lanes writing one canonical file through the display
        // pipeline, then decoded every saved thumbnail into memory;
        // fresh videos were the only ones actually writing, and that
        // write was not guaranteed to land. Saved videos are now a
        // file-exists check and nothing is decoded here.
        val thumbTasks: List<DownloadTask> =
            if (artworkAutoAllowed(autoThumbsEnabled(), manual = false)) {
                finished.filter { it.videoId.isNotBlank() }.distinctBy { it.videoId }
            } else {
                emptyList()
            }
        val orderedThumbs = missingFirst(thumbTasks) {
            !YoutubeThumbnail.hasThumbnailForVideo(it.videoId)
        }
        val thumbLanes = Semaphore(3)
        coroutineScope {
            orderedThumbs.map { task ->
                async {
                    thumbLanes.withPermit {
                        if (runCatching {
                                YoutubeThumbnail.ensureThumbnailForVideo(
                                    task.videoId, task.thumbnailUrl)
                            }.getOrDefault(false) &&
                            YoutubeThumbnail.hasThumbnailForVideo(task.videoId)
                        ) saved.incrementAndGet()
                    }
                }
            }.awaitAll()
        }

        // One group per channel; the logo is resolved once per channel.
        val groups = finished.groupBy { task ->
            task.author?.takeIf { it.isNotBlank() }?.let { normalizeChannelName(it) }
                ?: ""
        }.values.toList()
        // Resume: channels still missing a saved logo first, so a pass
        // killed mid-way picks up where it mattered instead of
        // re-walking saved channels from the top.
        val ordered = missingFirst(groups) { group ->
            // mod.57: missing means no name file, nothing else.
            val name = group.firstNotNullOfOrNull { it.author?.takeIf { a -> a.isNotBlank() } }
            name == null || !YoutubeThumbnail.hasLogoForName(name)
        }

        val lanes = Semaphore(3)
        if (artworkAutoAllowed(autoLogosEnabled(), manual = false)) coroutineScope {
            ordered.map { group ->
                async {
                    lanes.withPermit {
                        runChannel(group, online, saved)
                    }
                }
            }.awaitAll()
        }
        AppLog.event(
            AppLog.Category.DOWNLOADER,
            "artwork_backfill",
            mapOf("downloads" to finished.size, "saved" to saved.get(), "forced" to force),
        )
        saved.get()
    }

    private suspend fun runChannel(
        group: List<DownloadTask>,
        online: Boolean,
        saved: AtomicInteger,
    ) {
        val name = group.firstNotNullOfOrNull { it.author?.takeIf { a -> a.isNotBlank() } }
        val known = group.firstNotNullOfOrNull { task ->
            task.avatarUrl?.takeIf { it.isNotBlank() } ?: avatarFor(task.author)
        } ?: name?.let { YoutubeThumbnail.logoUrlForName(it) }
        // mod.56: a known URL with no saved file no longer blocks
        // re-resolution from the channel's own videos (the resolver
        // only short-circuits a saved file now).
        val logo = when {
            name != null && YoutubeThumbnail.hasLogoForName(name) -> known
            !online || name == null -> known
            else -> logoResolver?.resolveLogoUrl(
                name, group.map { it.videoId }, known,
            ) ?: known
        }
        // mod.57: write the channel's name file; that file is the
        // whole binding now. The old index/prefs writes stay as a
        // compatibility record only and nothing depends on them.
        if (name != null && logo != null && online &&
            runCatching { YoutubeThumbnail.ensureLogoForName(name, logo, 256) }
                .getOrDefault(false) &&
            YoutubeThumbnail.hasLogoForName(name)) {
            saved.incrementAndGet()
            runCatching { rememberAvatar(name, logo) }
            runCatching { YoutubeThumbnail.rememberLogoName(name, logo) }
        }
        if (name != null && YoutubeThumbnail.hasLogoForName(name)) {
            runCatching { YoutubeThumbnail.awaitLogoForName(name, 256) }
        }
    }
}

/**
 * Stable partition: items still missing something first, original
 * order kept inside each half. This is the backfill's resume rule -
 * after a kill, the next pass starts with the channels that never
 * got their logo instead of re-walking the saved ones.
 */
internal fun <T> missingFirst(items: List<T>, isMissing: (T) -> Boolean): List<T> {
    val missing = ArrayList<T>()
    val done = ArrayList<T>()
    for (item in items) {
        if (runCatching { isMissing(item) }.getOrDefault(true)) missing.add(item)
        else done.add(item)
    }
    return missing + done
}

/** mod.59: an automatic artwork download runs only when its switch is
 *  on; a manual one (long-press poster, save button) always runs. */
internal fun artworkAutoAllowed(autoEnabled: Boolean, manual: Boolean): Boolean =
    manual || autoEnabled
