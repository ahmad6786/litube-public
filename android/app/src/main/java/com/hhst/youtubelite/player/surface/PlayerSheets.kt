package com.hhst.youtubelite.player.surface

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import com.hhst.youtubelite.ui.components.watchSheetHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.ui.theme.SettingsTokens
import com.hhst.youtubelite.downloader.ui.DownloadEntries
import com.hhst.youtubelite.downloader.ui.DownloadUi
import com.hhst.youtubelite.extractor.VideoId
import com.hhst.youtubelite.player.PlayerUiState
import com.hhst.youtubelite.player.QueueItem
import com.hhst.youtubelite.player.engine.LoopMode
import com.hhst.youtubelite.ui.components.audioTrackLabel
import com.hhst.youtubelite.ui.components.AppSheetHandle
import com.hhst.youtubelite.ui.theme.AppStyle

sealed interface PlayerSheet {
    data object More : PlayerSheet
    data object SubtitleStyle : PlayerSheet
    data object Queue : PlayerSheet
    data object Chapters : PlayerSheet
    /** Searchable transcript (Atlas order #2 feature 10). */
    data object Transcript : PlayerSheet
    /** mod.63 suggestion 17: advance/delay subtitles to fix sync. */
    data object SubtitleTiming : PlayerSheet
}

sealed interface PlayerDialog {
    data object EndBehavior : PlayerDialog
    data object Quality : PlayerDialog
    data object Speed : PlayerDialog
    data object Resize : PlayerDialog
    data object Audio : PlayerDialog
    /** Caption track picker; same onSubtitle semantics as the chrome anchor menu. */
    data object Captions : PlayerDialog
    data object Info : PlayerDialog
    data object Cast : PlayerDialog
}

/** Anchored popup menus opened directly from the chrome. */
sealed interface PlayerAnchorMenu {
    data object Subtitles : PlayerAnchorMenu
}

/**
 * Typed dropdown row: [value] is handed back on pick (null for "Auto"/default);
 * [label] is displayed; [enabled] = false renders a non-clickable row.
 */
internal class OptionRow<T>(
    val value: T?,
    val label: String,
    val enabled: Boolean = true,
)

@Composable
fun PlayerSheetHost(
    sheet: PlayerSheet?,
    state: PlayerUiState,
    positionState: State<Long>,
    callbacks: PlayerSurfaceCallbacks,
    onDismiss: () -> Unit,
    onOpenDialog: (PlayerDialog) -> Unit,
    onNavigate: (PlayerSheet) -> Unit,
    onOpenQueue: (() -> Unit)? = null,
    // mod.63 suggestion 16: the surface owns the video view, so the
    // snapshot action is handed in from PlayerSurface.
    onSnapshot: (() -> Unit)? = null,
) {
    if (sheet == null) return
    val context = LocalContext.current
    val extrasPrefs = com.hhst.youtubelite.player.additions.rememberPlayerExtrasPrefs()
    val queueAdded = stringResource(R.string.queue_item_added)
    val jumpedTemplate = stringResource(R.string.jumped_to_segment)
    PlayerModalSheet(onDismiss = onDismiss, fullscreen = state.fullscreen && !state.mini) {
        when (sheet) {
            PlayerSheet.More -> MoreSheet(
                onQueue = onOpenQueue,
                onLoop = onOpenQueue?.let { { onDismiss(); onOpenDialog(PlayerDialog.EndBehavior) } },
                loopMode = state.loopMode,
                onSpeed = { onDismiss(); onOpenDialog(PlayerDialog.Speed) },
                // A downloaded file has one quality: the one that was downloaded.
                onQuality = if (com.hhst.youtubelite.player.additions.ExternalPlayerLauncher.isLocal(state.url)) null
                else ({ onDismiss(); onOpenDialog(PlayerDialog.Quality) }),
                showPip = state.pipAvailable,
                onResize = { onDismiss(); onOpenDialog(PlayerDialog.Resize) },
                onCast = {
                    onDismiss()
                    onOpenDialog(PlayerDialog.Cast)
                },
                onPip = { callbacks.onPip(); onDismiss() },
                onAudio = { onDismiss(); callbacks.onAudioMenuOpened(); onOpenDialog(PlayerDialog.Audio) },
                onSubtitleStyle = { onNavigate(PlayerSheet.SubtitleStyle) },
                // Transcript (order #2 feature 10): only while its
                // Settings toggle is on.
                onTranscript = if (com.hhst.youtubelite.player.additions.rememberTranscriptEnabled())
                    ({ onNavigate(PlayerSheet.Transcript) }) else null,
                onInfo = {
                    onDismiss()
                    onOpenDialog(PlayerDialog.Info)
                },
                onExternalPlayer = if (state.url.isNullOrBlank()) null else ({
                    com.hhst.youtubelite.player.additions.ExternalPlayerLauncher.open(context, state.url, state.title)
                    onDismiss()
                }),
                onDownload = {
                    DownloadEntries.single(
                        state.videoId,
                        state.title,
                        state.author,
                        state.videoId?.let(VideoId::thumbnailUrl),
                    )?.let { DownloadEntries.show(context, it) }
                    onDismiss()
                },
                onShare = { callbacks.onShare(); onDismiss() },
                onQueueAdd = {
                    state.videoId?.let { id ->
                        callbacks.onQueueAdd(QueueItem(id, VideoId.watchUrl(id), state.title, state.author, VideoId.thumbnailUrl(id)))
                        callbacks.onHint(queueAdded)
                    }
                    onDismiss()
                },
                // mod.63 suggestion 16: clean frame picture.
                onSnapshot = if (extrasPrefs.snapshotEnabled && onSnapshot != null) {
                    ({ onDismiss(); onSnapshot() })
                } else {
                    null
                },
                // mod.63 suggestion 17: subtitle sync fixing.
                onSubtitleTiming = if (extrasPrefs.subtitleOffsetEnabled) {
                    ({ onNavigate(PlayerSheet.SubtitleTiming) })
                } else {
                    null
                },
                // mod.63 suggestion 43: if the subtitles button is
                // hidden from the bar, captions stay reachable here.
                onCaptions = if (extrasPrefs.buttonLayoutEnabled &&
                    com.hhst.youtubelite.player.additions.PlayerButtonLayout
                        .visibleIds(extrasPrefs.buttonLayout)
                        .contains(com.hhst.youtubelite.player.additions.PlayerButtonId.SUBTITLES)
                ) {
                    null
                } else if (extrasPrefs.buttonLayoutEnabled) {
                    ({ onDismiss(); onOpenDialog(PlayerDialog.Captions) })
                } else {
                    null
                },
            )
            PlayerSheet.SubtitleTiming -> SubtitleTimingSheet(
                offsetMs = state.subtitleOffsetMs,
                onShift = callbacks::onSubtitleOffset,
                onReset = callbacks::onSubtitleOffsetReset,
                onBack = { onNavigate(PlayerSheet.More) },
                onDismiss = onDismiss,
            )
            PlayerSheet.SubtitleStyle -> SubtitleStyleEditor(
                style = state.subtitleStyle,
                coverUrl = state.videoId?.let { VideoId.thumbnailUrl(it) },
                onChange = callbacks::onSubtitleStyle,
                onBack = { onNavigate(PlayerSheet.More) },
                onDismiss = onDismiss,
            )
            PlayerSheet.Transcript -> com.hhst.youtubelite.player.additions.TranscriptSheet(
                videoId = state.videoId,
                onSeek = { callbacks.onSeek(it) },
                onDismiss = onDismiss,
            )
            PlayerSheet.Queue -> QueueSheet(
                items = state.queueItems,
                currentId = state.videoId,
                loopMode = state.loopMode,
                onItem = { callbacks.onQueueItem(it); onDismiss() },
                onClear = callbacks::onQueueClear,
                onRemove = callbacks::onQueueRemove,
                onLoop = { onOpenDialog(PlayerDialog.EndBehavior) },
                onClose = onDismiss,
                onMove = callbacks::onQueueMove,
                owner = state.queueOwner,
                onDownloadAll = {
                    DownloadUi.showBatchConfirm(context, DownloadEntries.queueSnapshot(state.queueItems))
                },
                onDownloadItem = { item ->
                    DownloadEntries.single(item)?.let { DownloadEntries.show(context, it) }
                },
            )
            PlayerSheet.Chapters -> ChaptersSheet(
                chapters = state.chapters,
                durationMs = state.durationMs,
                segments = state.sponsorSegments,
                positionState = positionState,
                fallbackThumb = state.videoId?.let { VideoId.thumbnailUrl(it) },
                onSeek = { startMs, label ->
                    callbacks.onSeek(startMs)
                    callbacks.onHint(jumpedTemplate.format(label))
                    onDismiss()
                },
                onPreviewSeek = { startMs, label ->
                    callbacks.onSeek(startMs)
                    callbacks.onHint(jumpedTemplate.format(label))
                },
                onDismiss = onDismiss,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerModalSheet(
    onDismiss: () -> Unit,
    fullscreen: Boolean = false,
    expanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (fullscreen) {
        FullscreenPlayerSheet(onDismiss, content)
        return
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("player-modal-sheet"),
        sheetState = sheetState,
        sheetMaxWidth = androidx.compose.ui.unit.Dp.Unspecified,
        containerColor = AppStyle.Panel,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        // Keep anchor constraints at window size: sizing the outer modifier would make Material calculate an expanded anchor at zero.
        Column((if (expanded) Modifier.fillMaxHeight(.94f) else Modifier)
            .fillMaxWidth().watchSheetHeight().navigationBarsPadding()) {
            AppSheetHandle()
            content()
        }
    }
}

@Composable
fun PlayerDialogHost(
    dialog: PlayerDialog?,
    state: PlayerUiState,
    callbacks: PlayerSurfaceCallbacks,
    onDismiss: () -> Unit,
    onCopyHint: (String) -> Unit = {},
    onRefreshCastState: () -> Unit = {},
) {
    if (dialog == null) return
    when (dialog) {
        PlayerDialog.EndBehavior -> OptionDialog(
            title = stringResource(R.string.settings_playback),
            rows = LoopMode.entries.map { OptionRow(it, stringResource(PlayerUi.loopLabelRes(it))) },
            selected = state.loopMode,
            onPick = { it?.let(callbacks::onLoopMode); onDismiss() },
            onDismiss = onDismiss,
            fullscreen = state.fullscreen && !state.mini,
            tag = "player-dialog-end-behavior",
        )
        PlayerDialog.Quality -> OptionDialog(
            title = stringResource(R.string.player_info_quality),
            rows = listOf(OptionRow<String>(null, stringResource(R.string.player_quality_auto))) +
                state.qualities.map { OptionRow(it, it) },
            selected = state.qualityLabel,
            onPick = { callbacks.onQuality(it); onDismiss() },
            onDismiss = onDismiss,
            fullscreen = state.fullscreen && !state.mini,
            tag = "player-dialog-quality",
        )
        PlayerDialog.Speed -> OptionDialog(
            title = stringResource(R.string.info_playback_speed),
            rows = PlayerUi.SpeedChoices.map { OptionRow(it, PlayerUi.speedLabel(it)) },
            selected = state.speed,
            onPick = { it?.let(callbacks::onSpeed); onDismiss() },
            onDismiss = onDismiss,
            fullscreen = state.fullscreen && !state.mini,
            tag = "player-dialog-speed",
        )
        PlayerDialog.Resize -> ResizeDialog(
            selected = state.resizeMode,
            onPick = { callbacks.onResize(it); onDismiss() },
            onDismiss = onDismiss,
            fullscreen = state.fullscreen && !state.mini,
        )
        PlayerDialog.Audio -> OptionDialog(
            title = stringResource(R.string.audio_track),
            rows = buildList<OptionRow<String>> {
                add(OptionRow(null, stringResource(if (state.loading && state.audioTracks.isEmpty()) R.string.a11y_loading else R.string.player_audio_default),
                    enabled = !state.loading || state.audioTracks.isNotEmpty()))
                state.audioTracks.forEach { add(OptionRow(it.key, audioTrackLabel(it))) }
            },
            selected = state.audioTrackKey,
            onPick = { callbacks.onAudioTrack(it); onDismiss() },
            onDismiss = onDismiss,
            fullscreen = state.fullscreen && !state.mini,
            tag = "player-dialog-audio",
        )
        PlayerDialog.Captions -> OptionDialog(
            title = stringResource(R.string.subtitles),
            rows = if (state.subtitleTracks.isEmpty()) {
                listOf(OptionRow<String>(null, stringResource(R.string.no_subtitles), enabled = false))
            } else {
                state.subtitleTracks.map { track ->
                    val lang = PlayerUi.languageLabel(track.language)
                    val auto = stringResource(R.string.local_subtitle_auto)
                    val label = track.label?.let { "$it · $auto" }
                        ?: if (track.autoGenerated) "$lang ${stringResource(R.string.subtitle_auto_generated)}" else lang
                    OptionRow(track.key, label)
                }
            },
            selected = if (state.subtitleEnabled) state.subtitleKey else null,
            onPick = { it?.let(callbacks::onSubtitle); onDismiss() },
            onDismiss = onDismiss,
            fullscreen = state.fullscreen && !state.mini,
            tag = "player-dialog-captions",
        )
        PlayerDialog.Info -> InfoDialog(
            state = state,
            onDismiss = onDismiss,
            onCopyHint = onCopyHint,
        )
        PlayerDialog.Cast -> CastDialog(
            state = state,
            onDevice = { callbacks.onCastDevice(it) },
            onStop = { callbacks.onCastStop(); onDismiss() },
            onShareLink = { callbacks.onShareCastLink() },
            onCloseLink = callbacks::onCloseCastLink,
            onRefresh = onRefreshCastState,
            onDiscovery = callbacks::onCastDiscovery,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun MoreSheet(
    onQueue: (() -> Unit)?,
    onLoop: (() -> Unit)?,
    loopMode: LoopMode,
    onSpeed: (() -> Unit)?,
    onQuality: (() -> Unit)?,
    showPip: Boolean,
    onResize: () -> Unit,
    onCast: () -> Unit,
    onPip: () -> Unit,
    onAudio: () -> Unit,
    onSubtitleStyle: () -> Unit,
    onTranscript: (() -> Unit)? = null,
    onInfo: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onQueueAdd: () -> Unit,
    onExternalPlayer: (() -> Unit)? = null,
    onSnapshot: (() -> Unit)? = null,
    onSubtitleTiming: (() -> Unit)? = null,
    onCaptions: (() -> Unit)? = null,
) {
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        onQuality?.let { MoreRow(R.drawable.ic_quality, stringResource(R.string.player_info_quality), it) }
        onSpeed?.let { MoreRow(R.drawable.ic_playback_speed, stringResource(R.string.info_playback_speed), it) }
        MoreRow(R.drawable.ic_track, stringResource(R.string.audio_track), onAudio)
        onCaptions?.let { MoreRow(R.drawable.ic_subtitles_on, stringResource(R.string.subtitles), it) }
        MoreRow(R.drawable.ic_subtitles_on, stringResource(R.string.subtitle_style), onSubtitleStyle)
        onSubtitleTiming?.let { MoreRow(R.drawable.ic_subtitles_on, stringResource(R.string.player_subtitle_timing), it) }
        onTranscript?.let { MoreRow(R.drawable.ic_subtitles_on, stringResource(R.string.transcript_title), it) }
        onSnapshot?.let { MoreRow(R.drawable.ic_snapshot, stringResource(R.string.player_snapshot), it) }
        MoreRow(R.drawable.ic_resize, stringResource(R.string.resize_mode), onResize)
        MoreDivider()
        onQueue?.let { MoreRow(R.drawable.ic_queue, stringResource(R.string.queue), it) }
        MoreRow(R.drawable.ic_queue_add, stringResource(R.string.add_to_queue), onQueueAdd)
        onLoop?.let { MoreRow(PlayerUi.loopIcon(loopMode), stringResource(PlayerUi.loopLabelRes(loopMode)), it) }
        MoreDivider()
        MoreRow(R.drawable.ic_cast, stringResource(R.string.cast), onCast)
        if (showPip) MoreRow(R.drawable.ic_pip, stringResource(R.string.pip), onPip)
        MoreRow(R.drawable.ic_download, stringResource(R.string.download), onDownload)
        MoreRow(R.drawable.ic_share, stringResource(R.string.share), onShare)
        onExternalPlayer?.let { MoreRow(R.drawable.ic_play, stringResource(R.string.player_open_external), it) }
        MoreDivider()
        MoreRow(R.drawable.ic_info, stringResource(R.string.info), onInfo)
    }
}

@Composable
private fun MoreDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
}

/**
 * Subpage of [PlayerSheet.More]: one header (back + title + close) and a radio list.
 * Replaces More rows in the same sheet instance so no popup stacks over an open sheet.
 */
@Composable
private fun <T> OptionSheet(
    title: String,
    tag: String,
    onBack: () -> Unit,
    onClose: () -> Unit,
    rows: List<OptionRow<T>>,
    selected: T?,
    onPick: (T?) -> Unit,
) {
    BackHandler { onBack() }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerIconButton(
            icon = R.drawable.ic_arrow_back,
            contentDescription = stringResource(R.string.a11y_back),
            onClick = onBack,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("player-sheet-back"),
        )
        Text(
            text = title,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            fontSize = SettingsTokens.TitleSize.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        PlayerIconButton(
            icon = R.drawable.ic_close,
            contentDescription = stringResource(R.string.close),
            onClick = onClose,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("player-sheet-close"),
        )
    }
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        for (row in rows) {
            val isSelected = row.value == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = SettingsTokens.RowHeight)
                    .clickable(enabled = row.enabled, role = Role.Button) { onPick(row.value) }
                    .padding(start = 24.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = row.label,
                    modifier = Modifier.weight(1f),
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    color = when {
                        !row.enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                if (isSelected) Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun MoreRow(icon: Int, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SettingsTokens.RowHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .padding(end = 16.dp)
                .size(24.dp),
        )
        Text(
            text = label,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * mod.63 suggestion 17: advance/delay the subtitles in 250 ms steps
 * until they match the speech. The value is saved for this video
 * only, and reset returns to the original sync.
 */
@Composable
private fun SubtitleTimingSheet(
    offsetMs: Long,
    onShift: (Long) -> Unit,
    onReset: () -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onBack() }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp)
            .testTag("player-subtitle-timing"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerIconButton(
            icon = R.drawable.ic_arrow_back,
            contentDescription = stringResource(R.string.a11y_back),
            onClick = onBack,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("player-sheet-back"),
        )
        Text(
            text = stringResource(R.string.player_subtitle_timing),
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            fontSize = SettingsTokens.TitleSize.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        PlayerIconButton(
            icon = R.drawable.ic_close,
            contentDescription = stringResource(R.string.close),
            onClick = onDismiss,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("player-sheet-close"),
        )
    }
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
        Text(
            text = stringResource(R.string.player_subtitle_timing_hint),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.player_subtitle_earlier),
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .clickable(role = Role.Button) {
                        onShift(-com.hhst.youtubelite.player.additions.SubtitleOffset.STEP_MS)
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .testTag("player-subtitle-earlier"),
            )
            Text(
                text = com.hhst.youtubelite.player.additions.SubtitleOffset.label(offsetMs),
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("player-subtitle-offset-value"),
            )
            Text(
                text = stringResource(R.string.player_subtitle_later),
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .clickable(role = Role.Button) {
                        onShift(com.hhst.youtubelite.player.additions.SubtitleOffset.STEP_MS)
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .testTag("player-subtitle-later"),
            )
        }
        Text(
            text = stringResource(R.string.player_subtitle_timing_reset),
            fontSize = 16.sp,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clickable(role = Role.Button, enabled = offsetMs != 0L) { onReset() }
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .testTag("player-subtitle-timing-reset"),
        )
    }
}
