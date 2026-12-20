package com.hhst.youtubelite.downloader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.ui.YoutubeThumb
import com.hhst.youtubelite.downloader.core.BatchSource
import com.hhst.youtubelite.downloader.core.DownloadBatch
import com.hhst.youtubelite.downloader.core.RemoveMode

// ---------------------------------------------------------------------------
// Downloads grouping (mod.8)
//
// The Downloads list groups downloaded videos instead of showing one flat
// list: a channel header per channel (mod.19 — tapping its icon opens a
// separate channel screen with that channel's videos); inside the channel
// screen, playlist groups, then series groups, then the remaining videos.
// Grouping is by NAME —
// the download record stores the channel name as text (no channel id)
// and the batch name for playlists (no playlist id, no series field) —
// so two channels or playlists that happen to share a name merge into
// one group. No database change is needed: everything here is computed
// from the records that already exist, so it works on videos that were
// downloaded before this version.
// ---------------------------------------------------------------------------

/** One downloaded playlist: videos downloaded as a whole playlist batch. */
data class DownloadPlaylistGroup(
    val name: String,
    /** First batch id with this name — opens the batch detail on tap. */
    val batchId: String,
    val items: List<DownloadItemUiState>,
)

/** One series inside a channel: videos whose titles share a prefix. */
data class DownloadSeriesGroup(
    val name: String,
    val items: List<DownloadItemUiState>,
)

/** One channel's downloaded videos, with its sub-groups. */
data class DownloadChannelGroup(
    val key: String,
    val channelName: String,
    val playlists: List<DownloadPlaylistGroup>,
    val series: List<DownloadSeriesGroup>,
    /** Videos with no playlist and no series (or a one-off prefix). */
    val other: List<DownloadItemUiState>,
) {
    val totalCount: Int get() =
        playlists.sumOf { it.items.size } + series.sumOf { it.items.size } + other.size
    /** Every downloaded video in the group (mod.55: logo resolution). */
    val videoIds: List<String> get() =
        playlists.flatMap { it.items } .plus(series.flatMap { it.items }).plus(other)
            .map { it.videoId }.distinct()
}

/**
 * Group the (already filter-applied) downloads. Order is first-seen:
 * channels appear in the order their first video appears in the list,
 * and inside a channel the playlist groups come first, then the series
 * groups, then the remaining videos.
 */
fun groupDownloads(
    items: List<DownloadItemUiState>,
    batches: Map<String, DownloadBatch>,
    unknownChannel: String,
    publishDates: Map<String, Long> = emptyMap(),
    // mod.62 suggestion 6: the chosen order inside each channel/series.
    // The default is the publish-date order that shipped before, so an
    // untouched setting moves nothing; channel order stays Ahmad's own.
    sort: com.hhst.youtubelite.downloader.additions.DownloadSort =
        com.hhst.youtubelite.downloader.additions.DownloadSort.PUBLISH_DATE,
): List<DownloadChannelGroup> {
    fun ordered(list: List<DownloadItemUiState>): List<DownloadItemUiState> =
        com.hhst.youtubelite.downloader.additions.sortDownloads(
            list, sort,
            publishMs = { publishDates[it.videoId] ?: 0L },
            createdAtMs = { it.createdAtMs },
            bytes = { downloadItemBytes(it) },
            name = { it.shownTitle },
        )
    val byChannel = linkedMapOf<String, MutableList<DownloadItemUiState>>()
    for (item in items) {
        val name = item.author?.takeIf { it.isNotBlank() } ?: unknownChannel
        byChannel.getOrPut(name) { mutableListOf() }.add(item)
    }
    return byChannel.map { (channelName, channelItems) ->
        // Playlist groups first (exact): items whose batch was created
        // from a whole playlist, grouped by the batch (playlist) NAME.
        // A video downloaded on its own — even from inside a playlist
        // page — has no link to the playlist, so it is not grouped here.
        val playlistByName = linkedMapOf<String, MutableList<DownloadItemUiState>>()
        val playlistBatchId = mutableMapOf<String, String>()
        val rest = mutableListOf<DownloadItemUiState>()
        for (item in channelItems) {
            val batch = item.batchId?.let { batches[it] }
            if (batch != null && batch.source == BatchSource.PLAYLIST) {
                playlistByName.getOrPut(batch.name) { mutableListOf() }.add(item)
                playlistBatchId.getOrPut(batch.name) { batch.id }
            } else {
                rest.add(item)
            }
        }
        // Series groups next (heuristic): a title prefix shared by 2+
        // videos of this channel, for videos not in a playlist.
        val prefixCounts = rest.mapNotNull { seriesPrefixOf(it.title, channelName) }
            .groupingBy { it }.eachCount()
        val seriesByName = linkedMapOf<String, MutableList<DownloadItemUiState>>()
        val other = mutableListOf<DownloadItemUiState>()
        for (item in rest) {
            val prefix = seriesPrefixOf(item.title, channelName)
            if (prefix != null && (prefixCounts[prefix] ?: 0) >= 2) {
                seriesByName.getOrPut(prefix) { mutableListOf() }.add(item)
            } else {
                other.add(item)
            }
        }
        DownloadChannelGroup(
            key = "channel-$channelName",
            channelName = channelName,
            playlists = playlistByName.map { (name, list) ->
                DownloadPlaylistGroup(name, playlistBatchId.getValue(name), ordered(list))
            },
            series = seriesByName.map { (name, list) -> DownloadSeriesGroup(name, ordered(list)) },
            other = ordered(other),
        )
    }
}

/**
 * The series prefix of a video title: the part before the first `|`,
 * `-` or `:`. Returns null when there is no usable prefix — no
 * separator, a separator at the start, a one-letter prefix, a very
 * long prefix (a sentence fragment, not a series name), or a prefix
 * that is just the channel name itself ("الدحيح | ..." is the channel,
 * not a series). A prefix only becomes a series when it repeats — that
 * check lives in [groupDownloads], not here.
 */
fun seriesPrefixOf(title: String, channelName: String): String? {
    val trimmed = title.trim()
    if (trimmed.isEmpty()) return null
    val sep = trimmed.indexOfAny(charArrayOf('|', '-', ':'))
    if (sep <= 0) return null
    val prefix = trimmed.substring(0, sep).trim()
    if (prefix.length < 2 || prefix.length > 40) return null
    if (prefix.equals(channelName.trim(), ignoreCase = true)) return null
    return prefix
}

/**
 * Bytes one download occupies (mod.20 item 4): the bytes actually
 * received, from the chunk records (receivedBytes) the DB already
 * keeps — chunks are only deleted on reset, restart-at-zero or
 * cancel, never on a successful publish, so a finished download still
 * reports its full size here. A file deleted outside the app no
 * longer occupies anything; a finished item whose chunk rows are
 * somehow gone falls back to the planned size (expectedBytes).
 */
internal fun downloadItemBytes(item: DownloadItemUiState): Long {
    if (item.fileMissing) return 0L
    if (item.progressBytes > 0L) return item.progressBytes
    return if (item.fullyDownloaded) item.expectedBytes?.coerceAtLeast(0L) ?: 0L else 0L
}

/** Bytes a whole channel group occupies: every video it shows. */
internal fun downloadGroupBytes(group: DownloadChannelGroup): Long {
    var total = 0L
    for (playlist in group.playlists) total += playlist.items.sumOf(::downloadItemBytes)
    for (series in group.series) total += series.items.sumOf(::downloadItemBytes)
    total += group.other.sumOf(::downloadItemBytes)
    return total
}

// ---------------------------------------------------------------------------
// Grouped list: same selection behaviour as the flat list
// (SelectableDownloads), but the rows are channel headers only (mod.19):
// tapping a channel's header row opens a separate channel screen
// (DownloadChannelPane) with that channel's videos (mod.21 item 2 —
// the whole row, not just the icon). The old inline expand/collapse
// dropdown under each header is gone.
// ---------------------------------------------------------------------------

@Composable
internal fun GroupedDownloads(
    groups: List<DownloadChannelGroup>,
    downloads: List<DownloadItemUiState>,
    avatars: Map<String, String> = emptyMap(),
    onOpenBatch: (String) -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpen: (DownloadItemUiState) -> Unit,
    onAction: (DownloadItemUiState, DownloadRowAction) -> Unit,
    onRemove: (DownloadItemUiState, RemoveMode) -> Unit,
    listState: LazyListState = rememberLazyListState(),
    onDownloadPoster: (DownloadChannelGroup) -> Unit = {},
) {
    var keys by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var deleting by remember { mutableStateOf<List<DownloadItemUiState>?>(null) }
    // Channel order is the user's: saved between opens, changed by the
    // arrows on a channel header, never re-sorted by the app.
    val orderContext = androidx.compose.ui.platform.LocalContext.current
    var orderedGroups by remember(groups) {
        mutableStateOf(ChannelOrder.apply(orderContext, groups))
    }
    val selected = downloads.filter { it.selectionKey in keys }
    val selecting = selected.isNotEmpty()
    LaunchedEffect(downloads.map { it.selectionKey }) {
        keys = keys.filter { key -> downloads.any { it.selectionKey == key } }
    }
    fun toggle(item: DownloadItemUiState) {
        keys = if (item.selectionKey in keys) keys - item.selectionKey else keys + item.selectionKey
    }
    BackHandler(selecting) { keys = emptyList() }
    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            DownloadSelectionToolbar(
                downloads = downloads,
                selected = selected,
                onToggleAll = { all -> keys = if (all) downloads.map { it.selectionKey } else emptyList() },
                onClearSelection = { keys = emptyList() },
                onBulkAction = { action, eligible -> eligible.forEach { onAction(it, action) }; keys = emptyList() },
                onDeleteRequest = { deleting = it },
            )
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            for (group in orderedGroups) {
                item(key = group.key) {
                    val index = orderedGroups.indexOf(group)
                    DownloadChannelGroupHeader(
                        group = group,
                        // mod.50: this was a hard null - a leftover from the
                        // mod.40 build - so a channel header never had a logo
                        // at all, whatever was saved for it. Back to the
                        // name-keyed map, which is what fills the store.
                        avatarUrl = avatarUrlFor(avatars, group.channelName),
                        onOpenChannel = onOpenChannel,
                        canMoveUp = index > 0,
                        canMoveDown = index in 0 until orderedGroups.lastIndex,
                        onMove = { delta ->
                            orderedGroups = ChannelOrder.move(orderContext, orderedGroups, group.channelName, delta)
                        },
                        onDownloadPoster = { onDownloadPoster(group) },
                    )
                }
            }
        }
    }
    deleting?.let { pending ->
        DeleteDialog(onDismiss = { deleting = null }, toTrash = LocalDownloadExtrasFlags.current.trash && pending.all { it.phase == com.hhst.youtubelite.downloader.core.DownloadPhase.COMPLETE }, onConfirm = { mode ->
            pending.forEach { onRemove(it, mode) }
            deleting = null
            keys = emptyList()
        })
    }
}

// ---------------------------------------------------------------------------
// Channel pane (mod.19): a separate screen for one channel's downloads,
// opened by tapping the channel's icon in the grouped list. Same content
// as the old inline expansion — playlist rows, series rows (still
// expandable inline here, inside this separate window), "Other videos"
// — with its own selection state, toolbar and delete dialog.
// ---------------------------------------------------------------------------

@Composable
internal fun DownloadChannelPane(
    group: DownloadChannelGroup,
    padding: PaddingValues,
    avatars: Map<String, String> = emptyMap(),
    searchQuery: String,
    onSearchQuery: (String) -> Unit,
    onOpenBatch: (String) -> Unit,
    onOpen: (DownloadItemUiState) -> Unit,
    onAction: (DownloadItemUiState, DownloadRowAction) -> Unit,
    onRemove: (DownloadItemUiState, RemoveMode) -> Unit,
    onDownloadPoster: (DownloadChannelGroup) -> Unit = {},
) {
    val downloads = remember(group) {
        group.playlists.flatMap { it.items } + group.series.flatMap { it.items } + group.other
    }
    var keys by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var deleting by remember { mutableStateOf<List<DownloadItemUiState>?>(null) }
    val selected = downloads.filter { it.selectionKey in keys }
    val selecting = selected.isNotEmpty()
    LaunchedEffect(downloads.map { it.selectionKey }) {
        keys = keys.filter { key -> downloads.any { it.selectionKey == key } }
    }
    fun toggle(item: DownloadItemUiState) {
        keys = if (item.selectionKey in keys) keys - item.selectionKey else keys + item.selectionKey
    }
    BackHandler(selecting) { keys = emptyList() }
    var expandedSeries by rememberSaveable { mutableStateOf(emptyList<String>()) }
    Column(Modifier.fillMaxSize().padding(padding)) {
        if (selecting) {
            DownloadSelectionToolbar(
                downloads = downloads,
                selected = selected,
                onToggleAll = { all -> keys = if (all) downloads.map { it.selectionKey } else emptyList() },
                onClearSelection = { keys = emptyList() },
                onBulkAction = { action, eligible -> eligible.forEach { onAction(it, action) }; keys = emptyList() },
                onDeleteRequest = { deleting = it },
            )
        }
        // Search in Downloads (mod.20 item 1): the same query as the
        // list — the groups are already computed from the filtered
        // items, so typing here refines this channel's videos.
        DownloadSearchField(
            query = searchQuery,
            onQueryChange = onSearchQuery,
            modifier = Modifier.fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        )
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            // Channel header (mod.19 item 3): the logo is visible here
            // too, not only in the grouped list. Tap does nothing — this
            // screen already is the channel — but long-press (mod.55)
            // offers downloading the channel poster here too.
            item(key = "${group.key}/header") {
                DownloadChannelGroupHeader(
                    group = group,
                    avatarUrl = avatarUrlFor(avatars, group.channelName),
                    onOpenChannel = {},
                    onDownloadPoster = { onDownloadPoster(group) },
                )
            }
            for (playlist in group.playlists) {
                item(key = "${group.key}/playlist-${playlist.name}") {
                    DownloadPlaylistGroupRow(playlist) { onOpenBatch(playlist.batchId) }
                }
            }
            for (series in group.series) {
                val seriesKey = "${group.key}/series-${series.name}"
                val expanded = seriesKey in expandedSeries
                item(key = seriesKey) {
                    DownloadSeriesGroupRow(
                        series = series,
                        expanded = expanded,
                        onToggle = {
                            expandedSeries = if (expanded) expandedSeries - seriesKey
                            else expandedSeries + seriesKey
                        },
                    )
                }
                if (expanded) {
                    items(series.items, key = { "video-${it.selectionKey}" }) { item ->
                        DownloadItemRow(item,
                            onOpen = { if (selecting) toggle(item) else onOpen(item) },
                            onLongClick = { toggle(item) },
                            selectionMode = selecting, selected = item.selectionKey in keys,
                            onAction = { onAction(item, it) })
                        DownloadHairline()
                    }
                }
            }
            if (group.other.isNotEmpty()) {
                item(key = "${group.key}/other-header") {
                    Text(
                        text = stringResource(R.string.subs_downloads_other_videos),
                        modifier = Modifier.fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(group.other, key = { "video-${it.selectionKey}" }) { item ->
                    DownloadItemRow(item,
                        onOpen = { if (selecting) toggle(item) else onOpen(item) },
                        onLongClick = { toggle(item) },
                        selectionMode = selecting, selected = item.selectionKey in keys,
                        onAction = { onAction(item, it) })
                    DownloadHairline()
                }
            }
        }
    }
    deleting?.let { pending ->
        DeleteDialog(onDismiss = { deleting = null }, toTrash = LocalDownloadExtrasFlags.current.trash && pending.all { it.phase == com.hhst.youtubelite.downloader.core.DownloadPhase.COMPLETE }, onConfirm = { mode ->
            pending.forEach { onRemove(it, mode) }
            deleting = null
            keys = emptyList()
        })
    }
}

/** Avatar URL for a channel name (mod.21 fix, item 1): exact match
 *  first, then a trim/case-insensitive match — the map is keyed by the
 *  directory's channel name while Downloads groups by the download
 *  record's author, and the two can differ in case or surrounding
 *  space, which used to miss the logo entirely. */
internal fun avatarUrlFor(avatars: Map<String, String>, channelName: String): String? {
    if (avatars.isEmpty()) return null
    avatars[channelName]?.let { return it }
    val wanted = com.hhst.youtubelite.extension.normalizeChannelName(channelName)
    return avatars.entries.firstOrNull {
        com.hhst.youtubelite.extension.normalizeChannelName(it.key) == wanted
    }?.value
}

/**
 * Channel logo, offline-first (mod.19 item 3, mod.21 fix item 1). The
 * avatar URL comes from the name-keyed map the Subscriptions ViewModel
 * records (ExtensionManager.subsChannelAvatars); the bytes come from
 * the mod.16 disk cache (cacheDir/yt-thumbs) — the same cache the
 * Subscriptions strip already fills whenever a channel is viewed
 * online, and the ViewModel prefetches into — plus the pinned store
 * for download thumbnails. Renders through the stock YoutubeThumb, so
 * it inherits its retry loop (up to 3 attempts with backoff) and its
 * on-resume re-check: the old hand-rolled single-shot await left the
 * first-letter circle on screen forever after one transient failure.
 * Nothing cached yet — or offline with no cache — falls back to the
 * first-letter circle, so the row never looks broken.
 */
@Composable
private fun DownloadChannelAvatar(
    channelName: String,
    avatarUrl: String?,
) {
    // mod.57: the channel's own logo file first, by name, no index and
    // no URL binding. It re-reads whenever a logo is saved anywhere
    // (logoVersion), so a background/manual save appears at once.
    val logoVersion by com.hhst.youtubelite.core.YoutubeThumbnail.logoVersion
        .collectAsState()
    var byName by remember(channelName) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    LaunchedEffect(channelName, logoVersion) {
        byName = runCatching {
            com.hhst.youtubelite.core.YoutubeThumbnail.awaitLogoForName(channelName, 256)
        }.getOrNull()
    }
    val saved = byName
    if (saved != null && !saved.isRecycled) {
        Image(
            bitmap = saved.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    YoutubeThumb(
        url = avatarUrl?.let { if (it.startsWith("//")) "https:$it" else it },
        modifier = Modifier.fillMaxSize(),
        placeholder = {
            Text(
                text = channelName.firstOrNull()?.uppercase().orEmpty(),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

/** Channel header: the WHOLE row (avatar + name + count) opens the
 *  channel screen (mod.21 item 2 — the avatar-only tap from mod.19
 *  was too small a target). Long-press (mod.55) offers downloading the
 *  channel poster/logo and pinning it in app data, for a channel whose
 *  logo never resolved on its own. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadChannelGroupHeader(
    group: DownloadChannelGroup,
    avatarUrl: String? = null,
    onOpenChannel: (String) -> Unit,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onMove: ((Int) -> Unit)? = null,
    onDownloadPoster: () -> Unit = {},
) {
    // Per-channel size (mod.20 item 4): video count plus the bytes
    // this channel's shown videos occupy, next to it in the header.
    val countText = stringResource(R.string.subs_downloads_count, group.totalCount)
    val sizeBytes = remember(group) { downloadGroupBytes(group) }
    val sizeText = DownloadPresentation.formatBytes(sizeBytes)
    var menuOpen by remember { mutableStateOf(false) }
    Box {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = { onOpenChannel(group.key) },
                onLongClick = { menuOpen = true },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // No channel avatar is stored with a download (only the name),
        // so the circle shows the channel's logo when the avatar map
        // has one for this name, else its first letter.
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            DownloadChannelAvatar(channelName = group.channelName, avatarUrl = avatarUrl)
        }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(
                text = group.channelName,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "$countText · $sizeText",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                maxLines = 1,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onMove != null) {
            val upLabel = stringResource(R.string.downloads_channel_move_up)
            val downLabel = stringResource(R.string.downloads_channel_move_down)
            if (canMoveUp) Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = upLabel,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp).rotate(270f)
                    .clickable(role = Role.Button) { onMove(-1) },
            )
            if (canMoveDown) Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = downLabel,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp).rotate(90f)
                    .clickable(role = Role.Button) { onMove(1) },
            )
        }
    }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.download_channel_poster_action)) },
            onClick = { menuOpen = false; onDownloadPoster() },
        )
    }
    }
}

/** Playlist group: tap opens the batch detail with all its videos. */
@Composable
private fun DownloadPlaylistGroupRow(
    playlist: DownloadPlaylistGroup,
    onOpen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_queue),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = playlist.name,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
            fontSize = 15.sp,
            lineHeight = 20.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.subs_downloads_count, playlist.items.size),
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(24.dp).padding(start = 4.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Series group: tap expands it inline to show its videos. */
@Composable
private fun DownloadSeriesGroupRow(
    series: DownloadSeriesGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(8.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
        Text(
            text = series.name,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
            fontSize = 15.sp,
            lineHeight = 20.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.subs_downloads_count, series.items.size),
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(24.dp).padding(start = 4.dp).rotate(if (expanded) 90f else 0f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
