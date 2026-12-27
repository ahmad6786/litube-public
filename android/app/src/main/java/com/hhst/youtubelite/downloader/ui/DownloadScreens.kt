package com.hhst.youtubelite.downloader.ui
import com.hhst.youtubelite.ui.design.CollapsingAppBar
import com.hhst.youtubelite.ui.design.rememberAppBarCollapseState
import androidx.compose.ui.input.nestedscroll.nestedScroll

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import com.hhst.youtubelite.ui.components.AppAlertDialog as AlertDialog
import com.hhst.youtubelite.ui.components.AppCheckbox as Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.hhst.youtubelite.ui.components.AppLinearProgressIndicator as LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import com.hhst.youtubelite.ui.components.AppSlider as Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import com.hhst.youtubelite.ui.components.AppSwitch as Switch
import androidx.compose.material3.Text
import com.hhst.youtubelite.ui.components.AppTextButton as TextButton
import com.hhst.youtubelite.ui.components.AppTopAppBar as TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hhst.youtubelite.R
import com.hhst.youtubelite.ui.design.AppIcon
import com.hhst.youtubelite.ui.theme.AppStyle
import com.hhst.youtubelite.ui.theme.SettingsTokens
import com.hhst.youtubelite.ui.theme.settingsAppBarHeight
import com.hhst.youtubelite.core.HapticsController
import com.hhst.youtubelite.core.YoutubeThumbnail
import com.hhst.youtubelite.downloader.core.DownloadPhase
import com.hhst.youtubelite.downloader.core.DownloadSettings
import com.hhst.youtubelite.downloader.core.DownloadStatus
import com.hhst.youtubelite.downloader.core.DownloadTarget
import com.hhst.youtubelite.downloader.core.RemoveMode
import com.hhst.youtubelite.ui.components.ConstrainedPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import org.koin.compose.koinInject

sealed class DownloadDest {
    data object List : DownloadDest()
    data class Batch(val batchId: String) : DownloadDest()
    data object Settings : DownloadDest()
    data object History : DownloadDest()
    // mod.62: trash bin (9) and local playlists (33).
    data object Trash : DownloadDest()
    data object Playlists : DownloadDest()
    data class Playlist(val playlistId: String) : DownloadDest()
    data class Channel(val channelKey: String) : DownloadDest()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadManagerScreen(
    viewModel: DownloadViewModel,
    initialBatchId: String?,
    newBatchRequests: kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.emptyFlow(),
    onClose: () -> Unit,
) {
    var dest by rememberSaveable(stateSaver = Saver(
        save = { d ->
            when (d) {
                DownloadDest.List -> "list"
                is DownloadDest.Batch -> "batch:${d.batchId}"
                DownloadDest.Settings -> "settings"
                DownloadDest.History -> "history"
                DownloadDest.Trash -> "trash"
                DownloadDest.Playlists -> "playlists"
                is DownloadDest.Playlist -> "playlist:${d.playlistId}"
                is DownloadDest.Channel -> "channel:${d.channelKey}"
            }
        },
        restore = { raw ->
            when {
                raw == "settings" -> DownloadDest.Settings
                raw == "history" -> DownloadDest.History
                raw == "trash" -> DownloadDest.Trash
                raw == "playlists" -> DownloadDest.Playlists
                raw.startsWith("playlist:") -> DownloadDest.Playlist(raw.removePrefix("playlist:"))
                raw.startsWith("batch:") -> DownloadDest.Batch(raw.removePrefix("batch:"))
                raw.startsWith("channel:") -> DownloadDest.Channel(raw.removePrefix("channel:"))
                else -> DownloadDest.List
            }
        },
    )) {
        mutableStateOf(
            if (!initialBatchId.isNullOrBlank()) DownloadDest.Batch(initialBatchId) else DownloadDest.List,
        )
    }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val haptics: HapticsController = koinInject()
    var pendingDelete by remember { mutableStateOf<DownloadItemUiState?>(null) }
    // mod.62 dialog targets: rename/note (34), schedule (10), playlist (33), sort (6).
    var renameTarget by remember { mutableStateOf<DownloadItemUiState?>(null) }
    var scheduleTarget by remember { mutableStateOf<DownloadItemUiState?>(null) }
    var playlistTarget by remember { mutableStateOf<DownloadItemUiState?>(null) }
    // mod.69: online description/comments for a downloaded video.
    var descriptionTarget by remember { mutableStateOf<DownloadItemUiState?>(null) }
    var commentsTarget by remember { mutableStateOf<DownloadItemUiState?>(null) }
    var sortDialog by remember { mutableStateOf(false) }
    // Hoisted so returning from a batch detail restores the list scroll position.
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // Keep one live snapshot while opening details/settings. A new cold Room
    // subscription in each pane briefly replaced existing downloads with an empty state.
    val downloads = remember(viewModel) { viewModel.observeDownloads() }
    val downloadItems = downloads.collectAsStateWithLifecycle<List<DownloadItemUiState>?>(null)
    // Batch directory (id -> batch: name + source) for the Downloads
    // grouping (mod.8): which batch — and whether it came from a whole
    // playlist — each downloaded video belongs to.
    val batchDirectory = remember(viewModel) { viewModel.observeBatchDirectory() }
    val batches = batchDirectory.collectAsStateWithLifecycle(emptyMap()).value
    var filter by rememberSaveable { mutableStateOf(ManagerFilter.ALL) }
    // Search in Downloads (mod.20 item 1): session-only, cleared when
    // the screen is left — like the Subscriptions search. Filters by
    // video title or channel name, in the grouped list, the flat list
    // and the separate channel window (the groups are computed from
    // the filtered items, so the window follows the same query).
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // Downloads grouping (mod.8): channel headers outside, playlist
    // and series rows inside, then the remaining videos — computed
    // from the filtered items, so the filter chips still apply.
    // Hoisted (mod.19) so the app-bar title and the channel pane can
    // use the same groups as the list pane.
    val unknownChannel = stringResource(R.string.subs_downloads_unknown_channel)
    // mod.62 extras state: per-download meta (display name, note, trash,
    // schedule), local playlists, the chosen sort, and each feature's
    // toggle. metaVersion bumps after every extras edit so rows, counts
    // and panes re-read the store in the same session.
    var metaVersion by remember { mutableIntStateOf(0) }
    val extrasStore = com.hhst.youtubelite.downloader.additions.DownloadExtrasStore
    val metaByTask = remember(metaVersion) { extrasStore.meta(context) }
    val playlists = remember(metaVersion) { extrasStore.playlists(context) }
    var sortMode by remember { mutableStateOf(extrasStore.sort(context)) }
    val extrasManager = remember {
        org.koin.core.context.GlobalContext.getOrNull()
            ?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>()
    }
    fun extrasEnabled(key: String, default: Boolean): Boolean =
        extrasManager?.isEnabled(key) ?: default
    val prefKeys = com.hhst.youtubelite.extension.PreferenceKeys
    val sortEnabled = extrasEnabled(prefKeys.DOWNLOADS_SORT_ENABLED, true)
    val trashEnabled = extrasEnabled(prefKeys.DOWNLOADS_TRASH_ENABLED, false)
    val playlistsEnabled = extrasEnabled(prefKeys.DOWNLOADS_PLAYLISTS_ENABLED, true)
    val extrasFlags = DownloadPresentation.ExtrasFlags(
        share = extrasEnabled(prefKeys.DOWNLOADS_SHARE_ENABLED, true),
        rename = extrasEnabled(prefKeys.DOWNLOADS_RENAME_ENABLED, true),
        playlists = playlistsEnabled,
        schedule = extrasEnabled(prefKeys.DOWNLOADS_SCHEDULE_ENABLED, true),
        trash = trashEnabled,
    )
    fun enrich(item: DownloadItemUiState): DownloadItemUiState {
        val meta = metaByTask[item.taskId] ?: return item
        return item.copy(
            displayName = meta.displayName,
            note = meta.note,
            scheduledAtMs = meta.scheduledAtMs,
            scheduleWifiOnly = meta.scheduleWifiOnly,
            durationMs = meta.durationMs,
        )
    }
    val searchText = searchQuery.trim().lowercase()
    val items = remember(downloadItems.value, filter, searchText, metaByTask) {
        val phases = DownloadPresentation.managerFilter(filter).phases
        downloadItems.value.orEmpty()
            .filter { phases == null || it.phase in phases }
            // mod.62: search also matches the display name and the note.
            .filter {
                com.hhst.youtubelite.downloader.additions.DownloadExtrasLogic
                    .matchesSearch(searchText, it.title, it.author, metaByTask[it.taskId])
            }
            .map { item ->
                val meta = metaByTask[item.taskId]
                if (meta == null) item else item.copy(
                    displayName = meta.displayName,
                    note = meta.note,
                    scheduledAtMs = meta.scheduledAtMs,
                    scheduleWifiOnly = meta.scheduleWifiOnly,
                    durationMs = meta.durationMs,
                )
            }
    }
    // Publish dates (real YouTube dates) drive the order inside each channel.
    // The app never stored them, so they are read once per video from its watch
    // page and kept: existing downloads are backfilled the first time they show.
    val publishDateFetcher: com.hhst.youtubelite.downloader.core.PublishDateFetcher = koinInject()
    var publishDates by remember {
        mutableStateOf(com.hhst.youtubelite.downloader.core.PublishDates.all(context))
    }
    // mod.37: keyed on the set of video ids, not on the list itself. Every
    // progress tick rebuilt the list and restarted this effect, which
    // cancelled the fetch in flight and began again from the first id - during
    // a download the backfill could never get past the first video.
    val dateBackfillIds = remember(items) { items.map { it.videoId }.distinct() }
    LaunchedEffect(dateBackfillIds) {
        val missing = dateBackfillIds
            .filter {
                com.hhst.youtubelite.downloader.core.PublishDates.get(context, it) == null &&
                    !com.hhst.youtubelite.downloader.core.PublishDates.isMissing(context, it)
            }
            .take(24)
        if (missing.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            for (id in missing) {
                val date = runCatching { publishDateFetcher.fetch(id) }.getOrNull()
                if (date == null) {
                    // A deleted or private video never returns a date. Note it
                    // so the next open does not ask for it again.
                    com.hhst.youtubelite.downloader.core.PublishDates.markMissing(context, id)
                    continue
                }
                com.hhst.youtubelite.downloader.core.PublishDates.put(context, id, date)
                withContext(Dispatchers.Main) { publishDates = publishDates + (id to date) }
            }
        }
    }
    val groups = remember(items, batches, publishDates, sortMode, sortEnabled) {
        groupDownloads(
            items, batches, unknownChannel, publishDates,
            sort = if (sortEnabled) sortMode
            else com.hhst.youtubelite.downloader.additions.DownloadSort.PUBLISH_DATE,
        )
    }
    // Flat list order (grouping off) follows the same chosen sort.
    val flatItems = remember(items, publishDates, sortMode, sortEnabled) {
        if (!sortEnabled) items else
            com.hhst.youtubelite.downloader.additions.sortDownloads(
                items, sortMode,
                publishMs = { publishDates[it.videoId] ?: 0L },
                createdAtMs = { it.createdAtMs },
                bytes = { downloadItemBytes(it) },
                name = { it.shownTitle },
            )
    }
    // Trashed downloads for the trash pane + header count. Only observed
    // when the trash is on or still holds something, so the normal list
    // keeps its single subscription.
    val hasTrash = metaByTask.values.any { it.trashedAtMs > 0L }
    val trashedFlow = remember(viewModel, trashEnabled, hasTrash) {
        if (trashEnabled || hasTrash) viewModel.observeTrashed()
        else kotlinx.coroutines.flow.flowOf(emptyList())
    }
    val trashedRaw = trashedFlow.collectAsStateWithLifecycle(emptyList()).value
    val trashedItems = remember(trashedRaw, metaByTask) {
        trashedRaw.filter { (metaByTask[it.taskId]?.trashedAtMs ?: 0L) > 0L }
            .map { enrich(it) }
            .sortedByDescending { metaByTask[it.taskId]?.trashedAtMs ?: 0L }
    }
    // Expired trash is purged on open, whatever the toggle says now.
    LaunchedEffect(Unit) { viewModel.purgeExpiredTrash(context) }
    // Downloads grouping toggle (Mod additions setting, default on):
    // grouped by channel / playlist / series, or the plain flat list.
    val extensionManager = remember {
        org.koin.core.context.GlobalContext.getOrNull()
            ?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>()
    }
    val downloadsGrouped = extensionManager
        ?.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_DOWNLOADS_GROUPED_ENABLED) ?: true
    // Channel avatar URLs by name (mod.19 item 3), recorded by the
    // Subscriptions ViewModel - read once per composition, like the
    // grouping toggle above.
    // mod.51: the durable index on disk first, then whatever the Subscriptions
    // load has in preferences. A cold start with no network now has both the
    // name and the URL, so the logo renders from the store.
    // mod.53: read again whenever he comes back to the list (the logo pass
    // in Settings writes new name -> URL pairs) and include the avatar each
    // download itself carries, so a channel known only from its downloads
    // still gets its logo. The old remember{} read once and never again.
    val itemAvatars = remember(items) {
        items.mapNotNull { item ->
            val author = item.author?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val url = item.avatarUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            author to url
        }.toMap()
    }
    // mod.55: bumped after a long-press poster download so the list
    // re-reads the logo index and the new logo shows at once.
    var avatarRefresh by remember { mutableIntStateOf(0) }
    // mod.56: a logo saved by the background pass while this screen is
    // open must appear at once, not after leaving and coming back. The
    // store bumps logoVersion on every logo save/index write; collecting
    // it here re-reads the index in the same session.
    val logoVersion by com.hhst.youtubelite.core.YoutubeThumbnail.logoVersion
        .collectAsState()
    val channelAvatars = remember(dest, itemAvatars, avatarRefresh, logoVersion) {
        // mod.54: one entry per channel on the normalised name, and a URL
        // whose logo file is saved in app data always beats one whose file
        // is not. The old putAll merge let a rotated, unsaved URL shadow
        // the saved one, so the row asked for a file that was never there.
        val merged = LinkedHashMap<String, String>()
        fun offer(name: String, url: String) {
            if (url.isBlank()) return
            val key = com.hhst.youtubelite.extension.normalizeChannelName(name)
            if (key.isEmpty()) return
            val existing = merged[key]
            merged[key] = when {
                existing == null -> url
                existing == url -> existing
                com.hhst.youtubelite.core.YoutubeThumbnail.hasLogo(existing) &&
                    !com.hhst.youtubelite.core.YoutubeThumbnail.hasLogo(url) -> existing
                else -> url
            }
        }
        com.hhst.youtubelite.core.YoutubeThumbnail.logoIndex()
            .forEach { (name, url) -> offer(name, url) }
        extensionManager?.subsChannelAvatars().orEmpty()
            .forEach { (name, url) -> offer(name, url) }
        itemAvatars.forEach { (name, url) -> offer(name, url) }
        merged
    }
    // Mod.21 fix, item 3: a file deleted outside the app is only
    // detected by the startup reconciler, which runs once per process
    // (App.onCreate) - delete files while the app is alive and Downloads
    // keeps showing them as playable until the next cold start. Re-probe
    // the published files when Downloads opens, so an externally deleted
    // video flips to "File not found" (still listed, with its thumbnail)
    // right away instead of failing on open.
    val startupReconciler: com.hhst.youtubelite.downloader.engine.DownloadStartupReconciler = koinInject()
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { startupReconciler.reconcilePublishedFiles() }
        }
    }
    // Mod.21 fix, items 1 + 3: Downloads itself warms the caches for
    // what it shows, so neither feature depends on Subscriptions having
    // run first. Channel avatars for the displayed groups are fetched
    // into the disk cache (disk-first via YoutubeThumbnail.await,
    // network only on a miss) - this covers already-downloaded channels
    // whose avatars were never prefetched. Thumbnails of finished
    // downloads are pinned (YoutubeThumbnail.ensurePinned), so they
    // survive the shared cache's eviction and render offline even after
    // the file is deleted outside the app. Both run in the background
    // and never block the list; each URL is attempted once per screen
    // open, so list re-emissions (progress ticks) don't re-fetch.
    val warmupScope = rememberCoroutineScope()
    val warmedAvatars = remember { mutableSetOf<String>() }
    val pinnedThumbs = remember { mutableSetOf<String>() }
    val pinningThumbs = remember { mutableSetOf<String>() }
    LaunchedEffect(items, channelAvatars) {
        // mod.59: automatic warmup obeys Ahmad's switches; manual
        // long-press and the save button do not consult them.
        val autoLogos = extensionManager?.isEnabled(
            com.hhst.youtubelite.extension.PreferenceKeys.DOWNLOADS_AUTO_LOGOS_ENABLED) ?: true
        val autoThumbs = extensionManager?.isEnabled(
            com.hhst.youtubelite.extension.PreferenceKeys.DOWNLOADS_AUTO_THUMBS_ENABLED) ?: true
        val freshAvatars = if (!autoLogos) emptyList() else groups.mapNotNull { group ->
            avatarUrlFor(channelAvatars, group.channelName)
                ?.let { group.channelName to it }
        }.filter { it.second !in warmedAvatars }
        // mod.48: the stored URL and the URL built from the video id - the row
        // renders whichever one answers, so both must be on disk.
        // mod.59: one by-id file per finished video.
        val freshThumbs = if (!autoThumbs) emptyList() else items.filter { it.phase == DownloadPhase.COMPLETE }
            .filter { it.videoId.isNotBlank() }
            .distinctBy { it.videoId }
            .filter { it.videoId !in pinnedThumbs && it.videoId !in pinningThumbs }
        if (freshAvatars.isEmpty() && freshThumbs.isEmpty()) return@LaunchedEffect
        warmedAvatars += freshAvatars.map { it.second }
        // mod.58: do NOT mark thumbnails pinned before the attempt.
        // Marking first and unmarking on failure never retriggered this
        // effect (its keys did not change), so one transient failure
        // left a fresh download unpinned for the whole screen session.
        // In-flight is tracked separately; only success is remembered.
        pinningThumbs += freshThumbs.map { it.videoId }
        warmupScope.launch(Dispatchers.IO) {
            // mod.25: avatars are saved too, so they render offline and are
            // not lost when the shared thumbnail cache evicts them.
            // Mod.32: a channel avatar belongs in the permanent logo store
            // (filesDir/channel-logos), not in the download-thumbnail store -
            // that store now has its own budget for video thumbnails only.
            // mod.53: only a success counts as warmed/pinned. Marking the
            // attempt before it ran meant one transient failure (a 429
            // during the logo pass, a dropped connection) left that logo a
            // letter and that thumbnail grey for the whole session.
            freshAvatars.forEach { (name, url) ->
                val ok = runCatching { YoutubeThumbnail.ensureLogoForName(name, url, 256) }
                    .getOrDefault(false) && YoutubeThumbnail.hasLogoForName(name)
                if (ok) {
                    // mod.54: index the pair only once the file is saved.
                    runCatching { YoutubeThumbnail.rememberLogoName(name, url) }
                } else {
                    synchronized(warmedAvatars) { warmedAvatars.remove(url) }
                }
            }
            freshThumbs.forEach { item ->
                val ok = runCatching {
                    YoutubeThumbnail.ensureThumbnailForVideo(item.videoId, item.thumbnailUrl)
                }.getOrDefault(false) && YoutubeThumbnail.hasThumbnailForVideo(item.videoId)
                synchronized(pinningThumbs) { pinningThumbs.remove(item.videoId) }
                if (ok) synchronized(pinnedThumbs) { pinnedThumbs.add(item.videoId) }
            }
        }
    }
    LaunchedEffect(newBatchRequests) {
        newBatchRequests.collect { dest = DownloadDest.Batch(it) }
    }


    fun handle(item: DownloadItemUiState, action: DownloadRowAction) {
        // Rows reference tasks through items: address them by itemId so the
        // coordinator's owned/skipped boundary holds across shared batches.
        val target = when (val id = item.itemId) {
            null -> DownloadTarget.Task(item.taskId)
            else -> DownloadTarget.Item(id)
        }
        if (item.skipped && action != DownloadRowAction.DELETE &&
            action != DownloadRowAction.COPY_ID && action != DownloadRowAction.RENAME &&
            action != DownloadRowAction.ADD_TO_PLAYLIST && action != DownloadRowAction.SHARE &&
            action != DownloadRowAction.DESCRIPTION && action != DownloadRowAction.COMMENTS) {
            return
        }
        if (action in listOf(DownloadRowAction.PAUSE, DownloadRowAction.RESUME, DownloadRowAction.CANCEL, DownloadRowAction.RETRY, DownloadRowAction.REDOWNLOAD))
            haptics.perform(HapticsController.Event.CONFIRM)
        when (action) {
            DownloadRowAction.PAUSE -> viewModel.pause(target)
            DownloadRowAction.RESUME -> viewModel.resume(target)
            DownloadRowAction.CANCEL -> viewModel.cancel(target)
            DownloadRowAction.RETRY -> viewModel.retryFailed(target)
            DownloadRowAction.REDOWNLOAD -> viewModel.redownload(target)
            DownloadRowAction.OPEN -> {
                // A downloaded video plays here, in this app's player; another app
                // only opens it when there is nothing local to play.
                val opened = com.hhst.youtubelite.player.additions.DownloadedVideoOpener.open(
                    context, item.videoId, item.shownTitle, item.author, item.publishedUris,
                )
                if (!opened) openUri(context, item.publishedUris.firstOrNull())
            }
            // mod.62 suggestion 35: share the file(s) themselves, with
            // their size in the chooser title.
            DownloadRowAction.SHARE -> shareFiles(context, item)
            DownloadRowAction.RENAME -> renameTarget = item
            DownloadRowAction.ADD_TO_PLAYLIST -> playlistTarget = item
            DownloadRowAction.SCHEDULE -> scheduleTarget = item
            DownloadRowAction.DESCRIPTION -> descriptionTarget = item
            DownloadRowAction.COMMENTS -> commentsTarget = item
            DownloadRowAction.COPY_ID -> copyId(context, item.videoId)
            DownloadRowAction.DELETE -> pendingDelete = item
        }
    }

    // mod.62 suggestion 9: with the trash on, deleting a finished
    // download moves it to the trash (file kept, restorable); anything
    // still downloading deletes exactly as before. With the trash off
    // this is the old instant delete, unchanged.
    val movedToTrashText = stringResource(R.string.download_moved_to_trash)
    fun removeWithTrash(item: DownloadItemUiState, mode: RemoveMode) {
        val finished = item.phase == DownloadPhase.COMPLETE ||
            item.status == DownloadStatus.FAILED ||
            item.status == DownloadStatus.CANCELLED
        if (trashEnabled && finished) {
            viewModel.moveToTrash(context, item)
            metaVersion++
            warmupScope.launch { snackbar.showSnackbar(movedToTrashText) }
        } else {
            viewModel.remove(item.target(), mode)
        }
    }

    // mod.55: long-press a channel in Downloads -> download its poster/
    // logo and pin it in app data, exactly like a video thumbnail.
    // Resolves the URL from the channel's own downloaded videos when
    // none is stored, shows it immediately, and says plainly whether
    // it worked.
    val posterScope = rememberCoroutineScope()
    val logoResolver: com.hhst.youtubelite.downloader.engine.ChannelLogoResolver = koinInject()
    val posterDone = stringResource(R.string.download_channel_poster_done)
    val posterFailed = stringResource(R.string.download_channel_poster_failed)
    fun downloadPoster(group: DownloadChannelGroup) {
        posterScope.launch {
            val ok = withContext(Dispatchers.IO) {
                val known = avatarUrlFor(channelAvatars, group.channelName)
                val url = runCatching {
                    logoResolver.resolveLogoUrl(group.channelName, group.videoIds, known)
                }.getOrNull()
                // mod.57: success is the channel's name file verified
                // on disk. The old code ignored the index write result
                // and reported success for a binding that never landed.
                (url != null &&
                    runCatching {
                        YoutubeThumbnail.ensureLogoForName(group.channelName, url, 256)
                    }.getOrDefault(false)) &&
                    YoutubeThumbnail.hasLogoForName(group.channelName)
            }
            if (ok) avatarRefresh++
            snackbar.showSnackbar(if (ok) posterDone else posterFailed)
        }
    }

    /**
     * Tapping a downloaded row: a playlist stays one card and opens its list,
     * a single video plays right away. Nothing to tap twice for.
     */
    fun openDownloaded(
        item: DownloadItemUiState,
        batches: Map<String, com.hhst.youtubelite.downloader.core.DownloadBatch>,
        openBatch: (String) -> Unit,
    ) {
        val batch = item.batchId?.let { batches[it] }
        if (batch != null && batch.source == com.hhst.youtubelite.downloader.core.BatchSource.PLAYLIST) {
            openBatch(batch.id)
        } else {
            handle(item, DownloadRowAction.OPEN)
        }
    }

    BackHandler {
        when (dest) {
            is DownloadDest.Playlist -> dest = DownloadDest.Playlists
            DownloadDest.List -> onClose()
            else -> dest = DownloadDest.List
        }
    }

    val appBar = rememberAppBarCollapseState(dest to filter,
        enabled = dest != DownloadDest.Settings && !downloadItems.value.isNullOrEmpty())
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(appBar.connection),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            CollapsingAppBar(appBar) { TopAppBar(
                expandedHeight = settingsAppBarHeight(),
                title = {
                    Text(
                        when (val current = dest) {
                            DownloadDest.Settings -> stringResource(R.string.download_settings)
                            DownloadDest.History -> stringResource(R.string.download_history)
                            DownloadDest.Trash -> stringResource(R.string.download_trash_title)
                            DownloadDest.Playlists -> stringResource(R.string.download_playlists_title)
                            is DownloadDest.Playlist -> playlists
                                .firstOrNull { it.id == current.playlistId }?.name
                                ?: stringResource(R.string.download_playlists_title)
                            is DownloadDest.Batch -> stringResource(R.string.download_batch_details)
                            is DownloadDest.Channel -> groups.firstOrNull { it.key == current.channelKey }?.channelName
                                ?: stringResource(R.string.downloads)
                            DownloadDest.List -> stringResource(R.string.downloads)
                        },
                    )
                },
                navigationIcon = {
                    val back = stringResource(R.string.navigate_back)
                    IconButton(
                        onClick = { if (dest != DownloadDest.List) dest = DownloadDest.List else onClose() },
                        modifier = Modifier.semantics { contentDescription = back },
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = null,
                            modifier = Modifier.padding(0.dp),
                        )
                    }
                },
                actions = {
                    if (dest is DownloadDest.List) {
                        val settings = stringResource(R.string.download_settings)
                        IconButton(
                            onClick = { dest = DownloadDest.Settings },
                            modifier = Modifier.semantics { contentDescription = settings },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings),
                                contentDescription = null,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
            ) }
        },
    ) { padding ->
        androidx.compose.runtime.CompositionLocalProvider(
            LocalDownloadExtrasFlags provides extrasFlags,
        ) {
        ConstrainedPage {
            when (val current = dest) {
                DownloadDest.List -> DownloadListPane(
                    listState = listState,
                    downloadItems = downloadItems,
                    items = flatItems,
                    groups = groups,
                    sortLabel = if (sortEnabled) sortLabel(sortMode) else null,
                    onSortClick = { sortDialog = true },
                    playlistsCount = if (playlistsEnabled) playlists.size else null,
                    onOpenPlaylists = { dest = DownloadDest.Playlists },
                    trashCount = if (trashEnabled || trashedItems.isNotEmpty()) trashedItems.size else null,
                    trashBytes = trashedItems.sumOf(::downloadItemBytes),
                    onOpenTrash = { dest = DownloadDest.Trash },
                    filter = filter,
                    onFilter = { filter = it },
                    searchQuery = searchQuery,
                    onSearchQuery = { searchQuery = it },
                    grouped = downloadsGrouped,
                    padding = padding,
                    avatars = channelAvatars,
                    onOpenBatch = { dest = DownloadDest.Batch(it) },
                    onOpenChannel = { dest = DownloadDest.Channel(it) },
                    onRemove = { item, mode -> removeWithTrash(item, mode) },
                    onAction = ::handle,
                    onOpenItem = { item -> openDownloaded(item, batches) { id -> dest = DownloadDest.Batch(id) } },
                    onDownloadPoster = ::downloadPoster,
                )
                is DownloadDest.Channel -> {
                    val group = groups.firstOrNull { it.key == current.channelKey }
                    if (group != null) {
                        DownloadChannelPane(
                            group = group,
                            padding = padding,
                            avatars = channelAvatars,
                            searchQuery = searchQuery,
                            onSearchQuery = { searchQuery = it },
                            onOpenBatch = { dest = DownloadDest.Batch(it) },
                            onOpen = { item -> openDownloaded(item, batches) { id -> dest = DownloadDest.Batch(id) } },
                            onRemove = { item, mode -> removeWithTrash(item, mode) },
                            onAction = ::handle,
                            onDownloadPoster = ::downloadPoster,
                        )
                    } else {
                        DownloadListPane(
                            listState = listState,
                            downloadItems = downloadItems,
                            items = flatItems,
                            groups = groups,
                            sortLabel = if (sortEnabled) sortLabel(sortMode) else null,
                            onSortClick = { sortDialog = true },
                            playlistsCount = if (playlistsEnabled) playlists.size else null,
                            onOpenPlaylists = { dest = DownloadDest.Playlists },
                            trashCount = if (trashEnabled || trashedItems.isNotEmpty()) trashedItems.size else null,
                            trashBytes = trashedItems.sumOf(::downloadItemBytes),
                            onOpenTrash = { dest = DownloadDest.Trash },
                            filter = filter,
                            onFilter = { filter = it },
                            searchQuery = searchQuery,
                            onSearchQuery = { searchQuery = it },
                            grouped = downloadsGrouped,
                            padding = padding,
                            avatars = channelAvatars,
                            onOpenBatch = { dest = DownloadDest.Batch(it) },
                            onOpenChannel = { dest = DownloadDest.Channel(it) },
                            onRemove = { item, mode -> removeWithTrash(item, mode) },
                            onAction = ::handle,
                            onOpenItem = { item -> openDownloaded(item, batches) { id -> dest = DownloadDest.Batch(id) } },
                            onDownloadPoster = ::downloadPoster,
                        )
                    }
                }
                is DownloadDest.Batch -> DownloadBatchPane(
                    batchId = current.batchId,
                    viewModel = viewModel,
                    padding = padding,
                    onAction = ::handle,
                    metaByTask = metaByTask,
                    onRemove = { item, mode -> removeWithTrash(item, mode) },
                )
                DownloadDest.Settings -> DownloadSettingsPane(
                    viewModel = viewModel,
                    padding = padding,
                )
                DownloadDest.History -> DownloadHistoryPane(
                    viewModel = viewModel,
                    downloadItems = downloadItems,
                    padding = padding,
                    onAction = ::handle,
                    snackbar = snackbar,
                )
                DownloadDest.Trash -> TrashPane(
                    items = trashedItems,
                    trashedAtByTask = metaByTask.mapValues { it.value.trashedAtMs },
                    keepDays = extrasStore.trashDays(context),
                    padding = padding,
                    onRestore = { item ->
                        viewModel.restoreFromTrash(context, item)
                        metaVersion++
                    },
                    onDeleteForever = { item ->
                        viewModel.deleteForever(context, item)
                        metaVersion++
                    },
                    onEmptyTrash = {
                        trashedItems.forEach { viewModel.deleteForever(context, it) }
                        metaVersion++
                    },
                )
                DownloadDest.Playlists -> PlaylistsPane(
                    playlists = playlists,
                    padding = padding,
                    onOpen = { dest = DownloadDest.Playlist(it.id) },
                    onCreate = { name ->
                        extrasStore.savePlaylists(context, playlists + newLocalPlaylist(name))
                        metaVersion++
                    },
                )
                is DownloadDest.Playlist -> {
                    val playlist = playlists.firstOrNull { it.id == current.playlistId }
                    if (playlist == null) {
                        PlaylistsPane(
                            playlists = playlists,
                            padding = padding,
                            onOpen = { dest = DownloadDest.Playlist(it.id) },
                            onCreate = { name ->
                                extrasStore.savePlaylists(
                                    context, playlists + newLocalPlaylist(name))
                                metaVersion++
                            },
                        )
                    } else {
                        val byTask = items.associateBy { it.taskId }
                        val playlistItems = playlist.taskIds.mapNotNull { byTask[it] }
                        PlaylistDetailPane(
                            playlist = playlist,
                            items = playlistItems,
                            padding = padding,
                            onPlayAll = { shuffle ->
                                com.hhst.youtubelite.player.additions.DownloadedVideoOpener
                                    .openPlaylist(
                                        context,
                                        playlistItems.map { item ->
                                            com.hhst.youtubelite.player.additions
                                                .DownloadedVideoOpener.PlaylistEntry(
                                                    item.videoId, item.shownTitle,
                                                    item.author, item.publishedUris,
                                                )
                                        },
                                        shuffle,
                                    )
                            },
                            onOpenItem = { item ->
                                openDownloaded(item, batches) { id ->
                                    dest = DownloadDest.Batch(id)
                                }
                            },
                            onAction = ::handle,
                            onRemoveFromPlaylist = { item ->
                                val logic = com.hhst.youtubelite.downloader.additions
                                    .DownloadExtrasLogic
                                extrasStore.savePlaylists(
                                    context,
                                    playlists.map {
                                        if (it.id == playlist.id) {
                                            logic.playlistRemove(it, item.taskId)
                                        } else it
                                    },
                                )
                                metaVersion++
                            },
                            onMove = { item, delta ->
                                val logic = com.hhst.youtubelite.downloader.additions
                                    .DownloadExtrasLogic
                                extrasStore.savePlaylists(
                                    context,
                                    playlists.map {
                                        if (it.id == playlist.id) {
                                            logic.playlistMove(it, item.taskId, delta)
                                        } else it
                                    },
                                )
                                metaVersion++
                            },
                            onRenamePlaylist = { name ->
                                extrasStore.savePlaylists(
                                    context,
                                    playlists.map {
                                        if (it.id == playlist.id) it.copy(name = name) else it
                                    },
                                )
                                metaVersion++
                            },
                            onDeletePlaylist = {
                                extrasStore.savePlaylists(
                                    context, playlists.filter { it.id != playlist.id })
                                metaVersion++
                                dest = DownloadDest.Playlists
                            },
                        )
                    }
                }
            }
        }
        }
    }

    pendingDelete?.let { item ->
        DeleteDialog(
            onDismiss = { pendingDelete = null },
            // mod.62: with the trash on, the dialog says the download
            // goes to the trash first instead of vanishing.
            toTrash = trashEnabled && (item.phase == DownloadPhase.COMPLETE ||
                item.status == DownloadStatus.FAILED ||
                item.status == DownloadStatus.CANCELLED),
            onConfirm = { mode ->
                haptics.perform(HapticsController.Event.CONFIRM)
                removeWithTrash(item, mode)
                pendingDelete = null
            },
        )
    }

    // mod.62 dialogs: sort (6), rename/note (34), schedule (10), playlist (33).
    if (sortDialog) {
        SortDialog(
            current = sortMode,
            onDismiss = { sortDialog = false },
            onPick = { picked ->
                sortMode = picked
                extrasStore.setSort(context, picked)
                sortDialog = false
            },
        )
    }
    renameTarget?.let { item ->
        RenameNoteDialog(
            item = item,
            onDismiss = { renameTarget = null },
            onSave = { displayName, note ->
                extrasStore.updateMeta(context, item.taskId) {
                    it.copy(displayName = displayName, note = note)
                }
                metaVersion++
                renameTarget = null
            },
        )
    }
    scheduleTarget?.let { item ->
        val scheduledText = stringResource(R.string.download_scheduled_done)
        val scheduleCancelledText = stringResource(R.string.download_schedule_cancelled)
        ScheduleDialog(
            item = item,
            onDismiss = { scheduleTarget = null },
            onSchedule = { triggerAtMs, wifiOnly ->
                viewModel.scheduleDownloadLater(context, item.taskId, triggerAtMs, wifiOnly)
                metaVersion++
                scheduleTarget = null
                warmupScope.launch { snackbar.showSnackbar(scheduledText) }
            },
            onCancelSchedule = {
                viewModel.cancelSchedule(context, item.taskId)
                metaVersion++
                scheduleTarget = null
                warmupScope.launch { snackbar.showSnackbar(scheduleCancelledText) }
            },
        )
    }
    playlistTarget?.let { item ->
        val addedText = stringResource(R.string.download_playlist_added)
        AddToPlaylistDialog(
            item = item,
            playlists = playlists,
            onDismiss = { playlistTarget = null },
            onAdd = { playlist ->
                val logic = com.hhst.youtubelite.downloader.additions.DownloadExtrasLogic
                extrasStore.savePlaylists(
                    context,
                    playlists.map {
                        if (it.id == playlist.id) logic.playlistAdd(it, item.taskId) else it
                    },
                )
                metaVersion++
                playlistTarget = null
                warmupScope.launch { snackbar.showSnackbar(addedText) }
            },
            onCreateAndAdd = { name ->
                val logic = com.hhst.youtubelite.downloader.additions.DownloadExtrasLogic
                extrasStore.savePlaylists(
                    context,
                    playlists + logic.playlistAdd(newLocalPlaylist(name), item.taskId),
                )
                metaVersion++
                playlistTarget = null
                warmupScope.launch { snackbar.showSnackbar(addedText) }
            },
        )
    }
    descriptionTarget?.let { item ->
        DownloadDescriptionSheet(item, onDismiss = { descriptionTarget = null })
    }
    commentsTarget?.let { item ->
        DownloadCommentsHost(item, onClose = { commentsTarget = null })
    }
}

@Composable
private fun DownloadListPane(
    listState: androidx.compose.foundation.lazy.LazyListState,
    downloadItems: State<List<DownloadItemUiState>?>,
    items: List<DownloadItemUiState>,
    groups: List<DownloadChannelGroup>,
    avatars: Map<String, String>,
    filter: ManagerFilter,
    onFilter: (ManagerFilter) -> Unit,
    searchQuery: String,
    onSearchQuery: (String) -> Unit,
    grouped: Boolean,
    padding: PaddingValues,
    onOpenBatch: (String) -> Unit,
    onOpenChannel: (String) -> Unit,
    onRemove: (DownloadItemUiState, RemoveMode) -> Unit,
    onAction: (DownloadItemUiState, DownloadRowAction) -> Unit,
    onOpenItem: (DownloadItemUiState) -> Unit,
    onDownloadPoster: (DownloadChannelGroup) -> Unit = {},
    // mod.62 entries: sort (6), local playlists (33), trash (9).
    sortLabel: String? = null,
    onSortClick: () -> Unit = {},
    playlistsCount: Int? = null,
    onOpenPlaylists: () -> Unit = {},
    trashCount: Int? = null,
    trashBytes: Long = 0L,
    onOpenTrash: () -> Unit = {},
) {
    val loaded = downloadItems.value
    // Total space used by downloads (mod.20 item 4): every downloaded
    // video, whatever the filter chips show — the bytes actually
    // received (see downloadItemBytes in DownloadGrouping.kt).
    val totalBytes = remember(downloadItems.value) {
        downloadItems.value.orEmpty().sumOf(::downloadItemBytes)
    }
    val totalSizeText = stringResource(R.string.downloads_total_size, DownloadPresentation.formatBytes(totalBytes))
    // mod.57: visible proof, counted from the logo files themselves.
    val logoVersionForCount by com.hhst.youtubelite.core.YoutubeThumbnail.logoVersion
        .collectAsState()
    val channelNames = remember(groups) { groups.map { it.channelName } }
    val savedLogos = remember(channelNames, logoVersionForCount) {
        com.hhst.youtubelite.core.YoutubeThumbnail.savedLogoCount(channelNames)
    }
    val logosSavedText = stringResource(
        R.string.downloads_logos_saved_count, savedLogos, channelNames.size)
    // mod.59: video-thumbnail counter from the same by-id files the rows
    // read, always visible next to the logo counter, so a clear-cache
    // test shows the number before and after. Plus the save button right
    // here at the top of Downloads - no settings hunt.
    val thumbVersionForCount by com.hhst.youtubelite.core.YoutubeThumbnail.thumbVersion
        .collectAsState()
    val finishedVideoIds = remember(downloadItems.value) {
        downloadItems.value.orEmpty()
            .filter { it.phase == DownloadPhase.COMPLETE && it.videoId.isNotBlank() }
            .map { it.videoId }.distinct()
    }
    val savedThumbs = remember(finishedVideoIds, thumbVersionForCount) {
        com.hhst.youtubelite.core.YoutubeThumbnail.savedThumbnailCount(finishedVideoIds)
    }
    val thumbsSavedText = stringResource(
        R.string.downloads_thumbs_saved_count, savedThumbs, finishedVideoIds.size)
    val logoBackfill: com.hhst.youtubelite.downloader.engine.LogoBackfill =
        org.koin.compose.koinInject()
    val logoState by logoBackfill.state.collectAsState()
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        // mod.60: compact header - size and both counters in two small
        // lines beside a small save button, so the channel list gets
        // the screen back. Counters and button behaviour unchanged.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = DownloadTokens.PageInset, end = DownloadTokens.PageInset, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = totalSizeText + "  •  " + logosSavedText,
                    fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = thumbsSavedText,
                    fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (logoState.running) {
                    Text(
                        text = stringResource(
                            R.string.download_save_all_progress,
                            logoState.saved, logoState.total,
                            logoState.thumbsSaved, logoState.thumbsTotal,
                        ),
                        fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (logoState.total > 0 || logoState.thumbsTotal > 0) {
                    Text(
                        text = if (logoState.failed > 0 || logoState.thumbsFailed > 0) {
                            stringResource(
                                R.string.download_save_all_partial,
                                logoState.saved, logoState.total,
                                logoState.thumbsSaved, logoState.thumbsTotal,
                                logoState.failed + logoState.thumbsFailed,
                            )
                        } else {
                            stringResource(
                                R.string.download_save_all_done,
                                logoState.saved, logoState.total,
                                logoState.thumbsSaved, logoState.thumbsTotal,
                            )
                        },
                        fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.size(8.dp))
            if (logoState.running) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(8.dp))
            }
            DownloadCapsuleButton(
                text = stringResource(R.string.download_save_missing_short),
                onClick = { logoBackfill.start() },
                enabled = !logoState.running,
                contentDescription = stringResource(R.string.download_save_all_now),
                compact = true,
            )
        }
        DownloadSearchField(
            query = searchQuery,
            onQueryChange = onSearchQuery,
            modifier = Modifier.fillMaxWidth()
                .padding(start = DownloadTokens.PageInset, end = DownloadTokens.PageInset, bottom = 4.dp),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = DownloadTokens.PageInset, end = DownloadTokens.PageInset, top = 4.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DownloadFilterChip(filter == ManagerFilter.ALL, stringResource(R.string.download_filter_all), compact = true) {
                onFilter(ManagerFilter.ALL)
            }
            DownloadFilterChip(filter == ManagerFilter.IN_PROGRESS, stringResource(R.string.download_filter_in_progress), compact = true) {
                onFilter(ManagerFilter.IN_PROGRESS)
            }
            DownloadFilterChip(filter == ManagerFilter.COMPLETED, stringResource(R.string.download_filter_completed), compact = true) {
                onFilter(ManagerFilter.COMPLETED)
            }
            // mod.62: sort choice, local playlists and the trash bin,
            // in the same chip row so the header stays compact.
            if (sortLabel != null) {
                DownloadFilterChip(false, stringResource(R.string.download_sort_chip, sortLabel), compact = true) {
                    onSortClick()
                }
            }
            if (playlistsCount != null) {
                DownloadFilterChip(false, stringResource(R.string.download_playlists_chip, playlistsCount), compact = true) {
                    onOpenPlaylists()
                }
            }
            if (trashCount != null) {
                DownloadFilterChip(
                    false,
                    stringResource(
                        R.string.download_trash_chip, trashCount,
                        DownloadPresentation.formatBytes(trashBytes)),
                    compact = true,
                ) { onOpenTrash() }
            }
        }
        DownloadHairline()
        if (loaded == null) {
            DownloadsLoading()
        } else if (items.isEmpty()) {
            if (searchQuery.isNotBlank()) NoSearchResults() else EmptyDownloads()
        } else if (grouped) {
            GroupedDownloads(groups, items,
                avatars = avatars,
                onOpenBatch = onOpenBatch,
                onOpenChannel = onOpenChannel,
                onOpen = onOpenItem, onAction = onAction, onRemove = onRemove,
                listState = listState, onDownloadPoster = onDownloadPoster)
        } else {
            SelectableDownloads(items, listState = listState,
                onOpen = onOpenItem, onAction = onAction, onRemove = onRemove)
        }
    }
}

/**
 * Search box for Downloads (mod.20 item 1): same look as the
 * Subscriptions search (surface row, search icon, clear button).
 * Lives here so both the list pane and the separate channel window
 * (DownloadGrouping.kt, same package) share it.
 */
@Composable
internal fun DownloadSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hint = stringResource(R.string.downloads_search_hint)
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(AppIcon.Search, Modifier.size(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        BasicTextField(
            query, onQueryChange,
            Modifier.weight(1f).padding(horizontal = 8.dp).testTag("downloads-search-input"),
            textStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    if (query.isEmpty()) {
                        Text(hint, fontSize = 14.sp, lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    field()
                }
            },
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(36.dp)) {
                AppIcon(AppIcon.Close, Modifier.size(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun NoSearchResults() {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.downloads_search_no_results),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = SettingsTokens.BodySize.sp,
            modifier = Modifier.padding(24.dp),
        )
    }
}

@Composable
private fun DownloadsLoading() {
    var showProgress by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        showProgress = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (showProgress) com.hhst.youtubelite.home.presentation.LoadingSpinner()
    }
}

@Composable
private fun EmptyDownloads() {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_download),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.size(44.dp),
            )
            Text(
                text = stringResource(R.string.download_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = SettingsTokens.BodySize.sp,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

/** An emitted null is a missing batch; no emission yet is still loading. */
private data class LoadedBatch(val value: BatchUiState?)

@Composable
private fun DownloadBatchPane(
    batchId: String,
    viewModel: DownloadViewModel,
    padding: PaddingValues,
    onAction: (DownloadItemUiState, DownloadRowAction) -> Unit,
    metaByTask: Map<String, com.hhst.youtubelite.downloader.additions.DownloadMeta> = emptyMap(),
    onRemove: (DownloadItemUiState, RemoveMode) -> Unit = { item, mode ->
        viewModel.remove(item.target(), mode)
    },
) {
    val batchFlow = remember(viewModel, batchId) { viewModel.observeBatch(batchId).map(::LoadedBatch) }
    val loaded = key(batchId) { batchFlow.collectAsStateWithLifecycle<LoadedBatch?>(null).value }
    val batch = loaded?.value
    // mod.62: display name / note / schedule show here too.
    val items = remember(batch, metaByTask) {
        batch?.items.orEmpty().map { item ->
            val meta = metaByTask[item.taskId] ?: return@map item
            item.copy(
                displayName = meta.displayName,
                note = meta.note,
                scheduledAtMs = meta.scheduledAtMs,
                scheduleWifiOnly = meta.scheduleWifiOnly,
                durationMs = meta.durationMs,
            )
        }
    }
    val stats = batch?.stats
    Column(Modifier.fillMaxSize().padding(padding)) {
        Text(
            text = batch?.name.orEmpty(),
            modifier = Modifier.padding(horizontal = DownloadTokens.PageInset, vertical = 12.dp),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = SettingsTokens.BodySize.sp,
        )
        if (stats != null && stats.total > 0) {
            val completedText = stringResource(R.string.download_batch_progress, stats.completed, stats.total)
            val failedText = if (stats.failed > 0) {
                stringResource(R.string.download_batch_failed_count, stats.failed)
            } else null
            Text(
                text = listOfNotNull(completedText, failedText).joinToString(" · "),
                modifier = Modifier.padding(horizontal = DownloadTokens.PageInset),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(
                progress = { stats.completed.toFloat() / stats.total.toFloat() },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DownloadTokens.PageInset, vertical = 8.dp)
                    .clip(RoundedCornerShape(2.dp)),
                trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f),
            )
        }
        // Batch controls mirror the per-row semantics offered by actionsFor.
        val target = { item: DownloadItemUiState ->
            item.itemId?.let(DownloadTarget::Item) ?: DownloadTarget.Task(item.taskId)
        }
        val pausable = remember(items) { items.filter {
            !it.skipped && it.status in setOf(
                DownloadStatus.RUNNING,
                DownloadStatus.PAUSING,
                DownloadStatus.WAITING_SYSTEM,
            )
        } }
        val resumable = remember(items) { items.filter {
            !it.skipped && it.status in setOf(
                DownloadStatus.PAUSED,
                DownloadStatus.WAITING_NETWORK,
                DownloadStatus.QUEUED,
            )
        } }
        if (items.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DownloadTokens.PageInset, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pausable.isNotEmpty()) {
                    TextButton(onClick = { pausable.forEach { viewModel.pause(target(it)) } }) {
                        Text(stringResource(R.string.download_pause_all))
                    }
                }
                if (resumable.isNotEmpty()) {
                    TextButton(onClick = { resumable.forEach { viewModel.resume(target(it)) } }) {
                        Text(stringResource(R.string.download_resume_all))
                    }
                }
            }
        }
        DownloadHairline()
        if (loaded == null) {
            DownloadsLoading()
        } else if (items.isEmpty()) {
            EmptyDownloads()
        } else {
            SelectableDownloads(items,
                onOpen = { onAction(it, DownloadRowAction.OPEN) }, onAction = onAction,
                onRemove = onRemove)
        }
    }

}

@Composable
private fun DownloadSettingsPane(
    viewModel: DownloadViewModel,
    padding: PaddingValues,
) {
    var wifi by remember { mutableStateOf(viewModel.prefs.wifiOnly()) }
    var quality by remember { mutableStateOf(viewModel.prefs.defaultQuality()) }
    var connections by remember { mutableIntStateOf(viewModel.prefs.maxConnections()) }
    val qualities = listOf("144p", "240p", "360p", "480p", "720p", "1080p", "1440p", "2160p")
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(padding)
            .padding(horizontal = DownloadTokens.PageInset),
    ) {
        SettingsRow(
            title = stringResource(R.string.download_wifi_only),
            subtitle = null,
            onClick = { wifi = !wifi; viewModel.setWifiOnly(wifi) },
            trailing = {
                Switch(checked = wifi, onCheckedChange = {
                    wifi = it
                    viewModel.setWifiOnly(it)
                })
            },
        )
        DownloadHairline()
        // mod.51: the pass he starts himself, with a counter that moves while it
        // runs and a line at the end saying what was saved and what was not.
        val logoBackfill: com.hhst.youtubelite.downloader.engine.LogoBackfill =
            org.koin.compose.koinInject()
        val logoState by logoBackfill.state.collectAsState()
        SettingsRow(
            title = stringResource(R.string.download_save_all_now),
            subtitle = when {
                logoState.running -> stringResource(
                    R.string.download_save_all_progress,
                    logoState.saved, logoState.total,
                    logoState.thumbsSaved, logoState.thumbsTotal,
                )
                logoState.total > 0 && (logoState.failed > 0 || logoState.thumbsFailed > 0) ->
                    stringResource(
                        R.string.download_save_all_partial,
                        logoState.saved, logoState.total,
                        logoState.thumbsSaved, logoState.thumbsTotal,
                        logoState.failed + logoState.thumbsFailed,
                    )
                logoState.total > 0 || logoState.thumbsTotal > 0 -> stringResource(
                    R.string.download_save_all_done,
                    logoState.saved, logoState.total,
                    logoState.thumbsSaved, logoState.thumbsTotal,
                )
                else -> stringResource(R.string.download_save_logos_now_summary)
            },
            onClick = { logoBackfill.start() },
            trailing = {
                if (logoState.running) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = stringResource(R.string.download_save_artwork_action),
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp,
                    )
                }
            },
        )
        DownloadHairline()
        // mod.59: automatic artwork switches. Off stops only the
        // automatic passes; the long-press poster download and the
        // save button above/in Downloads always work, and nothing
        // already saved is deleted.
        val artworkManager: com.hhst.youtubelite.extension.ExtensionManager =
            org.koin.compose.koinInject()
        var autoLogos by remember {
            mutableStateOf(artworkManager.isEnabled(
                com.hhst.youtubelite.extension.PreferenceKeys.DOWNLOADS_AUTO_LOGOS_ENABLED))
        }
        var autoThumbs by remember {
            mutableStateOf(artworkManager.isEnabled(
                com.hhst.youtubelite.extension.PreferenceKeys.DOWNLOADS_AUTO_THUMBS_ENABLED))
        }
        SettingsRow(
            title = stringResource(R.string.download_auto_logos),
            subtitle = stringResource(R.string.download_auto_logos_summary),
            onClick = {
                autoLogos = !autoLogos
                artworkManager.setEnabled(
                    com.hhst.youtubelite.extension.PreferenceKeys.DOWNLOADS_AUTO_LOGOS_ENABLED,
                    autoLogos)
            },
            trailing = {
                Switch(checked = autoLogos, onCheckedChange = {
                    autoLogos = it
                    artworkManager.setEnabled(
                        com.hhst.youtubelite.extension.PreferenceKeys.DOWNLOADS_AUTO_LOGOS_ENABLED, it)
                })
            },
        )
        DownloadHairline()
        SettingsRow(
            title = stringResource(R.string.download_auto_thumbs),
            subtitle = stringResource(R.string.download_auto_thumbs_summary),
            onClick = {
                autoThumbs = !autoThumbs
                artworkManager.setEnabled(
                    com.hhst.youtubelite.extension.PreferenceKeys.DOWNLOADS_AUTO_THUMBS_ENABLED,
                    autoThumbs)
            },
            trailing = {
                Switch(checked = autoThumbs, onCheckedChange = {
                    autoThumbs = it
                    artworkManager.setEnabled(
                        com.hhst.youtubelite.extension.PreferenceKeys.DOWNLOADS_AUTO_THUMBS_ENABLED, it)
                })
            },
        )
        DownloadHairline()
        Text(
            text = stringResource(R.string.download_quality),
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.download_quality_hint),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        qualities.forEach { option ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = DownloadTokens.MinTouch)
                    .clickable {
                        quality = option
                        viewModel.setDefaultQuality(option)
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(option, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface)
                if (quality == option) Icon(painterResource(R.drawable.ic_check), null,
                    Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface)
                else Spacer(Modifier.size(24.dp))
            }
        }
        DownloadHairline()
        Text(
            text = stringResource(R.string.download_connections, connections),
            modifier = Modifier.padding(top = 16.dp),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Slider(
            value = connections.toFloat(),
            onValueChange = {
                connections = it.toInt().coerceIn(DownloadSettings.MIN_CONNECTIONS, DownloadSettings.MAX_CONNECTIONS)
                viewModel.setMaxConnections(connections)
            },
            valueRange = DownloadSettings.MIN_CONNECTIONS.toFloat()..DownloadSettings.MAX_CONNECTIONS.toFloat(),
            steps = DownloadSettings.MAX_CONNECTIONS - DownloadSettings.MIN_CONNECTIONS - 1,
        )
        DownloadHairline()
        // mod.62: one toggle per new feature, organised in one section.
        DownloadExtrasSettingsSection()
    }
}

@Composable
private fun DownloadHistoryPane(
    viewModel: DownloadViewModel,
    downloadItems: State<List<DownloadItemUiState>?>,
    padding: PaddingValues,
    onAction: (DownloadItemUiState, DownloadRowAction) -> Unit,
    snackbar: SnackbarHostState,
) {
    val items = downloadItems.value
    val terminal = remember(items) { items.orEmpty().filter(DownloadPresentation::isTerminal) }
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }
    var deleteFiles by remember { mutableStateOf(false) }
    val clearedMessage = stringResource(R.string.download_history_cleared)
    val failedMessage = stringResource(R.string.download_failed)
    Column(Modifier.fillMaxSize().padding(padding)) {
        TextButton(
            onClick = { confirmClear = true },
            modifier = Modifier
                .padding(horizontal = DownloadTokens.PageInset)
                .heightIn(min = DownloadTokens.MinTouch),
        ) {
            Text(stringResource(R.string.download_clear_history))
        }
        DownloadHairline()
        if (items == null) {
            DownloadsLoading()
        } else if (terminal.isEmpty()) {
            EmptyDownloads()
        } else {
            LazyColumn {
                items(terminal, key = { it.taskId }) { item ->
                    DownloadItemRow(
                        item = item,
                        onOpen = { onAction(item, DownloadRowAction.OPEN) },
                        onAction = { onAction(item, it) },
                    )
                    DownloadHairline()
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = AppStyle.Panel,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.download_clear_history)) },
            text = {
                Column {
                    Text(stringResource(R.string.download_clear_history_message))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = deleteFiles, onCheckedChange = { deleteFiles = it })
                        Text(stringResource(R.string.download_delete_files), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch {
                        val outcome = runCatching { viewModel.clearHistory(deleteFiles) }
                        snackbar.showSnackbar(if (outcome.isSuccess) clearedMessage else failedMessage)
                    }
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}


@Composable
private fun SettingsRow(
    title: String,
    subtitle: String?,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = DownloadTokens.MinTouch)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing?.invoke()
    }
}

@Composable
internal fun DeleteDialog(
    onDismiss: () -> Unit,
    onConfirm: (RemoveMode) -> Unit,
    toTrash: Boolean = false,
) {
    var files by remember { mutableStateOf(false) }
    val haptic = com.hhst.youtubelite.ui.design.rememberHapticAction()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppStyle.Panel,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.download_delete)) },
        text = {
            if (toTrash) {
                // mod.62: nothing vanishes yet; the file stays for restore.
                Text(stringResource(R.string.download_delete_to_trash_hint))
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = DownloadTokens.MinTouch)
                        .toggleable(value = files, role = Role.Checkbox,
                            onValueChange = { haptic(); files = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = files, onCheckedChange = null)
                    Text(stringResource(R.string.download_delete_local_file), Modifier.padding(start = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(if (files) RemoveMode.RECORD_AND_FILES else RemoveMode.RECORD_ONLY)
            }) { Text(stringResource(R.string.download_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private fun openUri(context: Context, uri: String?) {
    val parsed = DownloadFileShare.parseOpenable(uri) ?: return
    runCatching { context.startActivity(DownloadFileShare.viewIntent(parsed)) }
}

/**
 * mod.62 suggestion 35: share the downloaded file itself (all of its
 * published files), real mime type, size in the chooser title so a
 * large file is never sent by surprise. The original stays put.
 */
private fun shareFiles(context: Context, item: DownloadItemUiState) {
    val uris = item.publishedUris.mapNotNull { DownloadFileShare.parseOpenable(it) }
    if (uris.isEmpty()) return
    val size = DownloadPresentation.formatBytes(downloadItemBytes(item))
    val title = item.shownTitle + " (" + size + ")"
    runCatching {
        context.startActivity(
            Intent.createChooser(
                DownloadFileShare.sendFilesIntent(uris, title, item.audioOnly),
                title,
            ).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}

private fun copyId(context: Context, videoId: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("videoId", videoId))
    Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
}

/** mod.38: the text for each thumbnail-save cause. */
private fun thumbnailFailureText(cause: com.hhst.youtubelite.core.ThumbnailFailure): Int = when (cause) {
    com.hhst.youtubelite.core.ThumbnailFailure.NO_URL -> R.string.thumbnail_fail_no_url
    com.hhst.youtubelite.core.ThumbnailFailure.NO_IMAGE -> R.string.thumbnail_fail_no_image
    com.hhst.youtubelite.core.ThumbnailFailure.OFFLINE -> R.string.thumbnail_fail_offline
    com.hhst.youtubelite.core.ThumbnailFailure.REFUSED -> R.string.thumbnail_fail_refused
    com.hhst.youtubelite.core.ThumbnailFailure.RATE_LIMITED -> R.string.thumbnail_fail_rate
    com.hhst.youtubelite.core.ThumbnailFailure.STORAGE -> R.string.thumbnail_fail_storage
    com.hhst.youtubelite.core.ThumbnailFailure.CORRUPT -> R.string.thumbnail_fail_corrupt
    com.hhst.youtubelite.core.ThumbnailFailure.UNKNOWN -> R.string.thumbnail_fail_unknown
}
