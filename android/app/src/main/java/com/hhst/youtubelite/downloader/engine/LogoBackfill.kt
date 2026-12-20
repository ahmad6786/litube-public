package com.hhst.youtubelite.downloader.engine

import com.hhst.youtubelite.core.YoutubeThumbnail
import com.hhst.youtubelite.downloader.core.DownloadPhase
import com.hhst.youtubelite.downloader.data.DownloadRepository
import com.hhst.youtubelite.downloader.io.NetworkKind
import com.hhst.youtubelite.downloader.io.NetworkMonitor
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.normalizeChannelName
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * mod.51: save every channel logo the app knows a URL for, and show how far it
 * got. The automatic pass does the same work quietly; this is the version he
 * starts himself and can watch, on any connection.
 */
class LogoBackfill(
    private val manager: ExtensionManager,
    private val repository: DownloadRepository,
    private val network: NetworkMonitor,
    /** mod.55: resolves logo URLs for downloaded channels that have
     *  none stored anywhere, instead of counting them failed. */
    private val logoResolver: ChannelLogoResolver? = null,
) {
    data class Progress(
        val running: Boolean = false,
        val saved: Int = 0,
        val total: Int = 0,
        val failed: Int = 0,
        val reason: String? = null,
        // mod.58: the button Ahmad presses himself must save missing
        // video thumbnails too, not logos only - he pressed it and the
        // two new videos stayed blank offline. Counted separately,
        // from files verified on disk, so the result cannot claim a
        // thumbnail it never pinned.
        val thumbsSaved: Int = 0,
        val thumbsTotal: Int = 0,
        val thumbsFailed: Int = 0,
    ) {
        val remaining: Int get() = (total - saved - failed).coerceAtLeast(0)
    }

    private val _state = MutableStateFlow(Progress())
    val state: StateFlow<Progress> = _state.asStateFlow()

    // mod.59: the button runs in its own scope, not the screen's. It used
    // to launch from the settings pane's rememberCoroutineScope, so
    // leaving that pane cancelled the pass - and because thumbnails ran
    // after slow channel-logo resolution, the cancellation landed before
    // a single missing thumbnail was downloaded. Pressing the button now
    // starts work that finishes whether he stays on the screen or not.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        if (_state.value.running) return
        scope.launch { run() }
    }

    suspend fun run() = withContext(Dispatchers.IO) {
        if (_state.value.running) return@withContext
        try {
            runPass()
        } finally {
            // Never leave running=true behind: a stuck flag made every
            // later press a no-op for the rest of the session.
            if (_state.value.running) _state.value = _state.value.copy(running = false)
        }
    }

    private suspend fun runPass() {
        // mod.56: full legacy-cache sweep into app data first, so a
        // later clear-cache cannot hide anything this pass saves.
        runCatching { YoutubeThumbnail.migrateLegacyArtwork() }
        // mod.53: one entry per channel, keyed by the normalised name. The
        // index keeps raw names and the preference map normalised ones, so
        // the same channel used to be counted twice, and a downloaded
        // channel with no known URL anywhere was left out of the total -
        // "125 of 125" while its row still showed a letter. Unresolved
        // downloaded channels now count as not saved.
        val pairs = LinkedHashMap<String, Pair<String, String>>()
        fun offer(name: String, url: String) {
            if (url.isBlank()) return
            val key = normalizeChannelName(name)
            if (key.isEmpty()) return
            val existing = pairs[key]
            pairs[key] = when {
                existing == null -> name to url
                existing.second == url -> existing
                YoutubeThumbnail.hasLogo(existing.second) && !YoutubeThumbnail.hasLogo(url) -> existing
                else -> name to url
            }
        }
        val downloaded = LinkedHashMap<String, String>()
        val downloadedVideos = LinkedHashMap<String, MutableList<String>>()
        YoutubeThumbnail.logoIndex().forEach { (name, url) -> offer(name, url) }
        runCatching { manager.subsChannelAvatars() }.getOrDefault(emptyMap())
            .forEach { (name, url) -> offer(name, url) }
        val finished = runCatching {
            repository.transact {
                allTasks().filter { it.phase == DownloadPhase.COMPLETE && !it.removed }
            }
        }.getOrDefault(emptyList())
        finished.forEach { task ->
            val name = task.author?.takeIf { it.isNotBlank() } ?: return@forEach
            downloaded[normalizeChannelName(name)] = name
            downloadedVideos.getOrPut(normalizeChannelName(name)) { mutableListOf() }
                .add(task.videoId)
            task.avatarUrl?.takeIf { it.isNotBlank() }?.let { offer(name, it) }
        }
        // mod.59: video thumbnails FIRST, before any channel-logo
        // resolution, one by-id file per finished video, downloaded
        // directly from the network and counted only from the file the
        // Downloads row reads offline. The button used to resolve logos
        // first and then count URL spellings through the display
        // pipeline, so a press could finish (or be cancelled by leaving
        // the screen) without a missing thumbnail ever being downloaded.
        val thumbTasks = finished
            .filter { it.videoId.isNotBlank() }
            .distinctBy { it.videoId }
        val thumbsTotal = thumbTasks.size
        var thumbsSaved = YoutubeThumbnail.savedThumbnailCount(thumbTasks.map { it.videoId })
        var thumbsFailed = 0
        _state.value = Progress(
            running = true, thumbsSaved = thumbsSaved, thumbsTotal = thumbsTotal)
        val thumbLanes = Semaphore(3)
        val thumbResults = coroutineScope {
            missingFirst(thumbTasks) {
                !YoutubeThumbnail.hasThumbnailForVideo(it.videoId)
            }.map { task ->
                async {
                    thumbLanes.withPermit {
                        val ok = runCatching {
                            YoutubeThumbnail.ensureThumbnailForVideo(
                                task.videoId, task.thumbnailUrl)
                        }.getOrDefault(false) &&
                            YoutubeThumbnail.hasThumbnailForVideo(task.videoId)
                        if (ok) {
                            synchronized(this@LogoBackfill) {
                                thumbsSaved = YoutubeThumbnail.savedThumbnailCount(
                                    thumbTasks.map { it.videoId })
                                _state.value = _state.value.copy(
                                    running = true,
                                    thumbsSaved = thumbsSaved,
                                    thumbsTotal = thumbsTotal,
                                )
                            }
                        }
                        ok
                    }
                }
            }.awaitAll()
        }
        thumbsSaved = YoutubeThumbnail.savedThumbnailCount(thumbTasks.map { it.videoId })
        thumbsFailed = thumbsTotal - thumbsSaved
        // mod.55: a downloaded channel with no known URL is resolved
        // from its own videos instead of being counted failed sight
        // unseen - that was every non-subscribed channel.
        if (logoResolver != null && network.current() != NetworkKind.NONE) {
            // mod.56: also re-resolve a downloaded channel whose known
            // URL has no saved file - that known-but-unsaved URL used
            // to block resolution forever. Parallel with a small bound;
            // the resolver itself retries with backoff.
            val needResolve = downloaded.entries.filter { (key, name) ->
                // mod.57: a channel needs resolving only when its name
                // file is missing and no known URL can fill it.
                val pair = pairs[key]
                !YoutubeThumbnail.hasLogoForName(name) &&
                    (pair == null || !YoutubeThumbnail.hasLogo(pair.second))
            }
            val lanes = Semaphore(3)
            val resolvedPairs = coroutineScope {
                needResolve.map { (key, name) ->
                    async {
                        lanes.withPermit {
                            val known = pairs[key]?.second
                            val resolved = runCatching {
                                logoResolver.resolveLogoUrl(
                                    name, downloadedVideos[key].orEmpty(), known,
                                )
                            }.getOrNull()
                            if (resolved != null && resolved != known) name to resolved else null
                        }
                    }
                }.awaitAll()
            }
            resolvedPairs.filterNotNull().forEach { (name, url) -> offer(name, url) }
        }
        val unresolved = downloaded.keys.count { it !in pairs }
        val total = pairs.size + unresolved
        var saved = 0
        var failed = unresolved
        var reason: String? = if (unresolved > 0) "no_url" else null
        _state.value = Progress(
            running = true, total = total,
            thumbsSaved = thumbsSaved, thumbsTotal = thumbsTotal,
            thumbsFailed = thumbsFailed)
        fun publish(running: Boolean) {
            _state.value = Progress(
                running, saved, total, failed, reason,
                thumbsSaved, thumbsTotal, thumbsFailed,
            )
        }
        publish(true)
        for ((_, pair) in pairs) {
            val (name, url) = pair
            // mod.57: saved means the channel's name file exists.
            if (YoutubeThumbnail.hasLogoForName(name)) {
                saved++
                publish(true)
                continue
            }
            if (network.current() == NetworkKind.NONE) {
                failed++
                reason = "no_network"
                publish(true)
                continue
            }
            // mod.54: the counter counts files on disk, verified after
            // the write - never attempts. "125 of 125" while a row still
            // showed a letter was a counter trusting the attempt.
            val ok = runCatching { YoutubeThumbnail.ensureLogoForName(name, url, 256) }
                .getOrDefault(false) && YoutubeThumbnail.hasLogoForName(name)
            if (ok) {
                YoutubeThumbnail.rememberLogoName(name, url)
                saved++
            } else {
                failed++
                reason = "fetch_failed"
            }
            publish(true)
        }
        publish(false)
    }
}
