package com.hhst.youtubelite.downloader.ui

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import com.hhst.youtubelite.ui.components.AppCheckbox
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.hhst.youtubelite.ui.components.AppLinearProgressIndicator as LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.ui.theme.AppStyle
import com.hhst.youtubelite.ui.theme.SettingsTokens
import com.hhst.youtubelite.core.HapticsController
import com.hhst.youtubelite.downloader.core.DownloadPhase
import com.hhst.youtubelite.downloader.core.DownloadStatus
import com.hhst.youtubelite.downloader.resolve.DownloadUnavailableReason
import com.hhst.youtubelite.ui.YoutubeThumb
import org.koin.compose.koinInject

/**
 * mod.62: which new row actions (share/rename/playlist/schedule) their
 * settings toggles allow, provided once by the downloads screen so every
 * row in every pane follows the same switches.
 */
val LocalDownloadExtrasFlags = compositionLocalOf { DownloadPresentation.ExtrasFlags() }

/**
 * Real thumbnail with the placeholder box as the load-failure fallback.
 *
 * mod.40: the URL stored on a download is whatever the screen that started it
 * had, and that is not always a plain i.ytimg.com video URL - a feed URL with
 * a query string, or a signed ggpht one, cannot be fetched and cannot be
 * rewritten to another size either. When the video id is known, the standard
 * URL built from it is passed as the fallback, so a row shows its image
 * whenever the id is valid, whatever the stored URL turned out to be.
 */
@Composable
fun DownloadThumbnail(url: String?, modifier: Modifier = Modifier, videoId: String? = null) {
    val built = videoId?.takeIf { it.isNotBlank() }
        ?.let { com.hhst.youtubelite.extractor.VideoId.thumbnailUrl(it) }
    // mod.59: the saved by-id file is read first - the same file the
    // counter counts and the button downloads. A row whose file exists
    // renders offline with no URL, memory or cache involved; the URL
    // pipeline below is only for rows not saved yet.
    val thumbVersion by com.hhst.youtubelite.core.YoutubeThumbnail.thumbVersion
        .collectAsState()
    var savedBitmap by remember(videoId, thumbVersion) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    LaunchedEffect(videoId, thumbVersion) {
        savedBitmap = com.hhst.youtubelite.core.YoutubeThumbnail
            .awaitThumbnailForVideo(videoId)
    }
    val bitmap = savedBitmap
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .aspectRatio(DownloadTokens.ThumbAspect)
                .clip(RoundedCornerShape(12.dp)),
        )
    } else {
        YoutubeThumb(
            url = url,
            fallbackUrl = built?.takeIf { it != url },
            modifier = modifier
                .aspectRatio(DownloadTokens.ThumbAspect)
                .clip(RoundedCornerShape(12.dp)),
        )
    }
}

@Composable
fun DownloadCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
    iconRes: Int = 0,
    compact: Boolean = false,
) {
    val desc = contentDescription ?: text
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = if (compact) 36.dp else DownloadTokens.MinTouch)
            .semantics { this.contentDescription = desc },
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.onSurface,
            contentColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
        contentPadding = if (compact) PaddingValues(horizontal = 12.dp, vertical = 4.dp)
            else PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (iconRes != 0) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(text, fontWeight = FontWeight.Medium,
            fontSize = if (compact) 12.sp else 14.sp,
            lineHeight = if (compact) 16.sp else 20.sp, maxLines = 1)
    }
}

@Composable
fun DownloadFilterChip(
    selected: Boolean,
    label: String,
    compact: Boolean = false,
    capsule: Boolean = false,
    onClick: () -> Unit,
) {
    val haptics: HapticsController = koinInject()
    Box(
        Modifier.heightIn(min = DownloadTokens.MinTouch).selectable(selected = selected, role = Role.Tab,
            onClick = { if (!selected) haptics.perform(HapticsController.Event.SELECTION); onClick() }),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.heightIn(min = if (compact) 32.dp else 36.dp)
            .background(if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant,
                if (capsule) CircleShape else RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 14.sp, lineHeight = 20.sp,
                color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun DownloadHairline() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outline.copy(alpha = DownloadTokens.DIVIDER_ALPHA),
    )
}

@Composable
fun DownloadItemRow(
    item: DownloadItemUiState,
    onOpen: () -> Unit,
    onAction: (DownloadRowAction) -> Unit,
    onLongClick: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false,
) {
    var moreExpanded by remember(item.itemId ?: item.taskId) { mutableStateOf(false) }
    val haptic = com.hhst.youtubelite.ui.design.rememberHapticAction()
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DownloadTokens.MinTouch)
            .combinedClickable(onClick = { if (selectionMode) haptic(); onOpen() }, onLongClick = onLongClick)
            .semantics { if (selectionMode) this.selected = selected }
            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent)
            .padding(horizontal = DownloadTokens.PageInset, vertical = 8.dp),
    ) {
        val stacked = maxWidth < 320.dp || LocalDensity.current.fontScale > 1.3f
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DownloadThumbnail(item.thumbnailUrl, Modifier.width(if (stacked) 96.dp else 112.dp), item.videoId)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = item.shownTitle,
                        minLines = 1,
                        modifier = overflowMarquee(),
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        fontWeight = FontWeight.Normal,
                        fontSize = SettingsTokens.BodySize.sp,
                        lineHeight = SettingsTokens.BodyLine.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = item.author.orEmpty(),
                        modifier = overflowMarquee(),
                        minLines = 1,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // mod.62: the note he wrote on this download, and a
                    // scheduled start still waiting for its time.
                    item.note?.takeIf { it.isNotBlank() }?.let { note ->
                        Text(
                            text = note,
                            modifier = overflowMarquee(),
                            minLines = 1,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (item.scheduledAtMs > 0L) {
                        Text(
                            text = stringResource(
                                if (item.scheduleWifiOnly) R.string.download_scheduled_wifi
                                else R.string.download_scheduled_any,
                                java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
                                    .format(java.util.Date(item.scheduledAtMs)),
                            ),
                            modifier = overflowMarquee(),
                            minLines = 1,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (!stacked) DownloadRowDetails(item, stacked = false)
                }
                if (selectionMode) AppCheckbox(selected, { onOpen() })
                val actions = DownloadPresentation.actionsFor(item, LocalDownloadExtrasFlags.current)
                val moreLabel = stringResource(R.string.download_more_actions)
                if (!selectionMode) Box {
                    IconButton(
                        onClick = { moreExpanded = true },
                        modifier = Modifier
                            .width(DownloadTokens.RowActionWidth).height(DownloadTokens.MinTouch)
                            .semantics { contentDescription = moreLabel },
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_more),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(DownloadTokens.Icon),
                        )
                    }
                    DropdownMenu(
                        expanded = moreExpanded,
                        onDismissRequest = { moreExpanded = false },
                        modifier = Modifier.widthIn(min = 200.dp, max = 280.dp).heightIn(max = 360.dp),
                        shape = RoundedCornerShape(12.dp),
                        containerColor = AppStyle.Panel,
                        shadowElevation = 4.dp,
                        tonalElevation = 0.dp,
                    ) {
                        actions.forEach { action ->
                            val label = actionLabel(action)
                            DropdownMenuItem(
                                text = { Text(label) },
                                leadingIcon = {
                                    Icon(painterResource(actionIcon(action)), contentDescription = null,
                                        modifier = Modifier.size(DownloadTokens.Icon), tint = MaterialTheme.colorScheme.onSurface)
                                },
                                onClick = {
                                    moreExpanded = false
                                    onAction(action)
                                },
                                modifier = Modifier.heightIn(min = DownloadTokens.MinTouch)
                                    .semantics { contentDescription = label },
                            )
                        }
                    }
                }
            }
            if (stacked) {
                Spacer(Modifier.height(8.dp))
                DownloadRowDetails(item, stacked = true)
            }
        }
    }
}

@Composable
private fun DownloadRowDetails(item: DownloadItemUiState, stacked: Boolean) {
    val phase = DownloadPresentation.phaseCopy(item)
    val phaseText = stringResource(phaseString(phase))
    val quality = item.qualityLabel.orEmpty()
    val size = item.expectedBytes?.let { DownloadPresentation.formatBytes(it) }.orEmpty()
    val kind = when {
        item.attachmentsOnly -> stringResource(R.string.download_kind_attachments)
        item.audioOnly -> stringResource(R.string.download_audio)
        else -> ""
    }
    val progressText = DownloadPresentation.progressText(
        item.status, item.progressBytes, item.expectedBytes,
        complete = item.phase == DownloadPhase.COMPLETE,
    )
    val failure = DownloadPresentation.failureReason(item)?.let { failureCopy(it) }
    // mod.67: duration from the downloaded file itself, read once off the
    // main thread and cached in the extras store. No network, ever; an
    // unreadable file simply shows no duration instead of a wrong number.
    val context = androidx.compose.ui.platform.LocalContext.current
    var durationMs by remember(item.taskId, item.durationMs) {
        mutableStateOf(item.durationMs)
    }
    LaunchedEffect(item.taskId, item.phase, item.publishedUris) {
        if (durationMs > 0L || item.phase != DownloadPhase.COMPLETE ||
            item.fileMissing || item.publishedUris.isEmpty()
        ) return@LaunchedEffect
        val read = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            readLocalDurationMs(context, item.publishedUris)
        }
        if (read > 0L) {
            durationMs = read
            com.hhst.youtubelite.downloader.additions.DownloadExtrasStore
                .updateMeta(context, item.taskId) { it.copy(durationMs = read) }
        }
    }
    val duration = DownloadPresentation.formatDuration(durationMs).orEmpty()
    Column(Modifier.fillMaxWidth()) {
        val meta = listOf(kind, quality, size, duration).filter { it.isNotBlank() }.joinToString(" · ")
        // Preserve normal row height across status changes; stacked rows grow with their text.
        if (stacked && meta.isNotBlank()) Text(
            text = meta,
            modifier = overflowMarquee(),
            minLines = 1,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.9f),
            lineHeight = 16.sp,
        )
        Text(
            text = if (stacked) phaseText else listOf(meta, phaseText).filter { it.isNotBlank() }.joinToString(" · "),
            modifier = overflowMarquee(),
            minLines = 1,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            lineHeight = 16.sp,
        )
        if (!item.audioOnly && item.fullyDownloaded && failure == null) {
            // mod.68: re-read the saved position when the screen resumes
            // (returning from the player), so the bar updates in place
            // instead of waiting for the list to be rebuilt.
            var resumeVersion by remember { mutableIntStateOf(0) }
            val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
            DisposableEffect(lifecycle) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeVersion++
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }
            val watch = remember(item.videoId, resumeVersion) {
                com.hhst.youtubelite.player.additions.WatchProgress.get(context, item.videoId)
            }
            if (watch != null && watch.positionMs > 0L) {
                Spacer(Modifier.height(6.dp))
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f),
                            androidx.compose.foundation.shape.RoundedCornerShape(2.dp),
                        ),
                ) {
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .fillMaxWidth(watch.fraction.coerceIn(0.02f, 1f))
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Text(
                    text = watch.timeLabel(),
                    minLines = 1,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!stacked || failure != null || !progressText.isNullOrBlank()) Text(
            text = failure ?: progressText.orEmpty(),
            modifier = overflowMarquee(),
            minLines = 1,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            fontSize = 12.sp,
            color = if (failure != null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            lineHeight = 16.sp,
        )
        Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(2.dp)) {
            if (DownloadPresentation.isActivePhase(item.phase) &&
                item.status != DownloadStatus.FAILED && item.status != DownloadStatus.CANCELLED &&
                (item.status == DownloadStatus.RUNNING || item.progressBytes > 0L)) {
                val fraction = if (item.phase == DownloadPhase.TRANSFER) {
                    DownloadPresentation.progressFraction(item.progressBytes, item.expectedBytes)
                } else null
                val barModifier = Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp))
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = barModifier,
                        trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f))
                } else if (item.status == DownloadStatus.RUNNING) {
                    LinearProgressIndicator(modifier = barModifier,
                        trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f))
                }
            }
        }
    }
}

@Composable
private fun overflowMarquee(): Modifier = if (com.hhst.youtubelite.ui.design.LocalMotionScale.current > 0f) {
    Modifier.fillMaxWidth().basicMarquee(iterations = 3, initialDelayMillis = 1_500, velocity = 24.dp)
} else Modifier.fillMaxWidth()

@Composable
internal fun actionLabel(action: DownloadRowAction): String = stringResource(
    when (action) {
        DownloadRowAction.PAUSE -> R.string.action_pause
        // mod.42: "استكمال التحميل" - continuing what is on disk, not a fresh start.
        DownloadRowAction.RESUME -> R.string.download_continue
        DownloadRowAction.CANCEL -> R.string.cancel
        DownloadRowAction.RETRY -> R.string.retry
        DownloadRowAction.REDOWNLOAD -> R.string.download_redownload
        DownloadRowAction.OPEN -> R.string.download_open
        DownloadRowAction.SHARE -> R.string.download_share_file
        DownloadRowAction.RENAME -> R.string.download_rename_note
        DownloadRowAction.ADD_TO_PLAYLIST -> R.string.download_add_to_playlist
        DownloadRowAction.SCHEDULE -> R.string.download_schedule
        DownloadRowAction.DESCRIPTION -> R.string.video_description
        DownloadRowAction.COMMENTS -> R.string.comments_title
        DownloadRowAction.COPY_ID -> R.string.download_copy_id
        DownloadRowAction.DELETE -> R.string.download_delete
    },
)

@Composable
private fun failureCopy(reason: String): String = when {
    reason == "ENOSPC" -> stringResource(R.string.download_reason_storage)
    reason == "ENOMEM" || reason.startsWith("Failed to allocate") -> stringResource(R.string.download_reason_memory)
    reason == "403" || reason == "http-403" -> stringResource(R.string.download_reason_forbidden)
    // mod.37: name what actually happened to the link instead of a generic line.
    reason == "MEDIA_URL_EXPIRED" -> stringResource(R.string.download_reason_url_expired)
    reason == "MEDIA_SESSION_CHANGED" -> stringResource(R.string.download_reason_session)
    reason == "MEDIA_OBJECT_CHANGED" -> stringResource(R.string.download_reason_object_changed)
    reason.startsWith("429:") || reason == "http-429" -> stringResource(R.string.download_reason_rate_limit)
    DownloadUnavailableReason.entries.any { it.name == reason } ->
        unavailableCopy(reason)
    // mod.37: the engine's own tokens ("no-source", "verify", "trim-range",
    // "missing-source", "empty-output"...) used to be printed in the row, in
    // English, inside an Arabic list. Each one now says what happened; the
    // exact token stays in the log.
    reason == "no-source" || reason == "missing-source" ->
        stringResource(R.string.download_reason_no_streams)
    reason == "verify" -> stringResource(R.string.download_reason_incomplete)
    // mod.41: the server refused to serve a byte range, or the body it sent was
    // not the object the plan asked for. Both used to reach the row as a raw
    // engine token in capitals.
    reason == "MEDIA_RANGE_IGNORED" || reason == "MEDIA_RANGE_MISSING" ||
        reason == "fallback-full" || reason == "range-416" || reason == "range-mismatch" ||
        reason == "MEDIA_RANGE_MISMATCH" || reason == "MEDIA_LENGTH_MISMATCH" ->
        stringResource(R.string.download_reason_range)
    reason == "length-mismatch" || reason == "total-mismatch" ->
        stringResource(R.string.download_reason_size_mismatch)
    reason == "trim-range" || reason == "trim-read" ||
        reason == "empty-output" || reason == "missing-input" ->
        stringResource(R.string.download_reason_trim)
    // Any other bare engine token (lowercase, hyphenated, no spaces) is not
    // something to read; a real message ("Read timed out") is kept as it is.
    BARE_TOKEN.matches(reason) -> stringResource(R.string.download_reason_unknown)
    else -> reason
}

/** An engine token, not a message: "delete-failed", "invalid-publish-uri"… */
private val BARE_TOKEN = Regex("[a-z][a-z0-9-]*")

internal fun actionIcon(action: DownloadRowAction): Int = when (action) {
    DownloadRowAction.PAUSE -> R.drawable.ic_pause
    DownloadRowAction.RESUME -> R.drawable.ic_play
    DownloadRowAction.RETRY, DownloadRowAction.REDOWNLOAD -> R.drawable.ic_replay
    DownloadRowAction.OPEN -> R.drawable.ic_play
    DownloadRowAction.SHARE -> R.drawable.ic_share
    DownloadRowAction.RENAME -> R.drawable.ic_edit
    DownloadRowAction.ADD_TO_PLAYLIST -> R.drawable.ic_queue_add
    DownloadRowAction.SCHEDULE -> R.drawable.ic_schedule
    DownloadRowAction.DESCRIPTION -> R.drawable.ic_info
    DownloadRowAction.COMMENTS -> R.drawable.ic_comment
    DownloadRowAction.COPY_ID -> R.drawable.ic_copy
    DownloadRowAction.CANCEL -> R.drawable.ic_close
    DownloadRowAction.DELETE -> R.drawable.ic_delete
}

internal fun phaseString(phase: PhaseCopy): Int = when (phase) {
    PhaseCopy.RESOLVING -> R.string.download_phase_resolve
    PhaseCopy.TRANSFERRING -> R.string.download_phase_transfer
    PhaseCopy.WAITING_PROCESS -> R.string.download_phase_waiting_process
    PhaseCopy.WAITING_NETWORK -> R.string.download_waiting_network
    PhaseCopy.MERGING -> R.string.download_phase_merging
    PhaseCopy.SAVING -> R.string.download_phase_saving
    PhaseCopy.COMPLETE -> R.string.download_complete
    PhaseCopy.FILE_NOT_FOUND -> R.string.download_file_not_found
    PhaseCopy.PAUSED -> R.string.download_paused
    PhaseCopy.FAILED -> R.string.download_failed
    PhaseCopy.CANCELLED -> R.string.download_cancelled
    PhaseCopy.QUEUED -> R.string.download_queued
}


/**
 * mod.67: read a downloaded file's duration from the file itself with
 * MediaMetadataRetriever over its published local uri. Local only — a
 * content/file uri never touches the network. 0 when unreadable.
 */
private fun readLocalDurationMs(context: android.content.Context, uris: List<String>): Long {
    for (raw in uris) {
        val uri = DownloadFileShare.parseOpenable(raw) ?: continue
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val ms = retriever
                .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            if (ms > 0L) return ms
        } catch (_: Exception) {
            // Try the next published file; unknown stays unknown.
        } finally {
            runCatching { retriever.release() }
        }
    }
    return 0L
}
