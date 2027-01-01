package com.hhst.youtubelite.subscriptions.presentation

import com.hhst.youtubelite.ui.design.labelResource
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import com.hhst.youtubelite.R
import com.hhst.youtubelite.home.domain.AppendState
import com.hhst.youtubelite.home.domain.FeedItem
import com.hhst.youtubelite.watch.domain.toProvisional
import com.hhst.youtubelite.home.presentation.LoadingSpinner
import com.hhst.youtubelite.home.presentation.PillButton
import com.hhst.youtubelite.library.domain.SignInPrompt
import com.hhst.youtubelite.library.presentation.LibraryMessageCard
import com.hhst.youtubelite.library.presentation.LibrarySkeleton
import com.hhst.youtubelite.subscriptions.domain.*
import com.hhst.youtubelite.ui.components.MainTab
import com.hhst.youtubelite.ui.components.MainNavigationBar
import com.hhst.youtubelite.ui.design.*
import com.hhst.youtubelite.ui.design.appDescription
import androidx.compose.ui.res.stringResource
import com.hhst.youtubelite.dearrow.rememberDeArrowTitle
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import com.hhst.youtubelite.ui.components.AppAlertDialog
import com.hhst.youtubelite.ui.components.AppTextButton
import com.hhst.youtubelite.subscriptions.additions.SubsDurationFilter
import com.hhst.youtubelite.subscriptions.additions.SubsSection
import com.hhst.youtubelite.subscriptions.additions.durationFilterOf
import com.hhst.youtubelite.subscriptions.additions.formatSnoozeUntil
import com.hhst.youtubelite.subscriptions.additions.fullyHiddenChannelIds
import com.hhst.youtubelite.subscriptions.additions.isAutoBlocked
import com.hhst.youtubelite.subscriptions.additions.publishedDaysAgo
import com.hhst.youtubelite.subscriptions.additions.sectionOf
import com.hhst.youtubelite.subscriptions.additions.withinWindow
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import com.hhst.youtubelite.settings.presentation.CustomWindowDaysDialog
import com.hhst.youtubelite.dearrow.VideoArtwork

@Composable
fun SubscriptionsScreen(state: SubscriptionsUiState, onAction: (SubscriptionsAction) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().background(DesignTokens.Background).testTag("subscriptions-screen")) {
        val width = maxWidth.value
        val gridState = rememberLazyGridState()
        val listState = rememberLazyListState()
        val channelListState = rememberLazyListState()
        val channelStripState = rememberLazyListState()
        // Header behaviour (Mod additions setting; default Pinned): in
        // Collapsing mode the header slides away as you scroll and comes
        // back on scroll-down. The fraction is driven 1:1 by the scroll
        // delta in headerScrollConnection — no animation, no thresholds,
        // no snap-back — so the feed moves exactly with the finger and
        // videos never jump. The old collapsing header animated the height
        // independently of the finger and snapped back at the top, which is
        // what made videos jump up/down while scrolling.
        val headerFractionState = remember { mutableFloatStateOf(1f) }
        val headerFullHeightState = remember { mutableIntStateOf(0) }
        val headerCollapsingState = rememberUpdatedState(state.headerCollapsing)
        // Fully shown again whenever the mode or the overlay changes.
        LaunchedEffect(state.headerCollapsing, state.overlay) { headerFractionState.floatValue = 1f }
        val headerScrollConnection = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (!headerCollapsingState.value || headerFullHeightState.intValue <= 0) return Offset.Zero
                    val full = headerFullHeightState.intValue.toFloat()
                    if (available.y < 0 && headerFractionState.floatValue > 0f) {
                        // Scrolling up: collapse the header first; the feed
                        // below slides up by exactly the consumed amount.
                        val collapse = minOf(-available.y, headerFractionState.floatValue * full)
                        headerFractionState.floatValue -= collapse / full
                        return Offset(0f, -collapse)
                    }
                    if (available.y > 0 && headerFractionState.floatValue < 1f) {
                        // Scrolling down: expand the header first, then the feed scrolls.
                        val expand = minOf(available.y, (1f - headerFractionState.floatValue) * full)
                        headerFractionState.floatValue += expand / full
                        return Offset(0f, expand)
                    }
                    return Offset.Zero
                }
            }
        }
        var displayedChannel by rememberSaveable { mutableStateOf(state.selectedChannel?.channelId) }
        var displayedChip by rememberSaveable { mutableStateOf(state.selectedChip) }
        // Fully hidden channels (mod.7): all three sections hidden — they
        // do not appear in the avatar strip or anywhere in the feed below.
        // The strip and the feed both read this one set, so a hidden
        // channel vanishes from both at once.
        val fullyHiddenChannelIds = remember(state.hiddenSections) { fullyHiddenChannelIds(state.hiddenSections) }
        // Custom channel order (mod.16): when Ahmad has dragged the strip
        // into his own order, the strip follows it (channels missing from
        // the stored order — new subscriptions — go last in server order);
        // otherwise the server order stands (channels with new content
        // first, see readyChannels in the ViewModel).
        val orderedChannels = remember(state.channels, state.channelOrder) {
            val ready = state.channels as? SubscriptionsChannels.Ready ?: return@remember state.channels
            val order = state.channelOrder
            if (order.isEmpty()) state.channels
            else ready.copy(channels = order.mapNotNull { id -> ready.channels.firstOrNull { it.channelId == id } } +
                ready.channels.filter { it.channelId !in order })
        }
        // Pinned first (mod.18): pinned channels stay ahead of the rest
        // in the strip, whatever the manual order says — the stored
        // order is partitioned the same way in the ViewModel on drag,
        // and here for the seeded/server order (no drag yet).
        val pinnedFirstChannels = remember(orderedChannels, state.pinnedChannels, state.pinChannelsEnabled) {
            val ready = orderedChannels as? SubscriptionsChannels.Ready ?: return@remember orderedChannels
            if (!state.pinChannelsEnabled || state.pinnedChannels.isEmpty()) orderedChannels
            else ready.copy(channels = ready.channels.filter { it.channelId in state.pinnedChannels } +
                ready.channels.filter { it.channelId !in state.pinnedChannels })
        }
        // Channels the strip actually shows: the scroll effects below must
        // index into this filtered list, not the raw directory — a fully
        // hidden channel has no strip row, so an index taken from the raw
        // list could point past the end of the strip. (mod.17: a selected
        // group narrows the strip to that group's channels, the same way
        // the feed below is filtered.)
        val visibleChannels = remember(pinnedFirstChannels, fullyHiddenChannelIds, state.selectedGroup, state.groupOf, state.snoozedChannels, state.blockedChannels) {
            (pinnedFirstChannels as? SubscriptionsChannels.Ready)?.channels
                ?.filter { it.channelId !in fullyHiddenChannelIds }
                ?.filter { it.channelId !in state.snoozedChannels }
                // Video blocker (mod.20 item 9): a blocked channel has
                // no avatar in the strip, like a fully hidden channel.
                ?.filter { it.channelId !in state.blockedChannels }
                ?.filter { state.selectedGroup == null || state.groupOf[it.channelId] == state.selectedGroup }
        }
        val leadingUpdate = visibleChannels
            ?.firstOrNull()?.takeIf { it.hasNewContent }?.channelId
        LaunchedEffect(leadingUpdate) {
            // A keyed LazyRow otherwise keeps the previous first channel anchored after reordering.
            if (leadingUpdate != null && state.selectedChannel == null) channelStripState.scrollToItem(0)
        }
        LaunchedEffect(state.selectedChannel?.channelId) {
            val id = state.selectedChannel?.channelId ?: return@LaunchedEffect
            val index = visibleChannels?.indexOfFirst { it.channelId == id } ?: -1
            if (index >= 0) channelStripState.animateScrollToItem((index - 1).coerceAtLeast(0))
        }
        LaunchedEffect(state.selectedChannel?.channelId, state.selectedChip) {
            if (displayedChannel != state.selectedChannel?.channelId || displayedChip != state.selectedChip) {
                gridState.scrollToItem(0)
                listState.scrollToItem(0)
            }
            displayedChannel = state.selectedChannel?.channelId
            displayedChip = state.selectedChip
        }
        // New-video counts per channel (mod.3): unwatched videos in the
        // loaded feed for each channel, after the window filter and
        // excluding hidden sections — shown as a number badge on the
        // channel's avatar circle. Covers loaded items only.
        val feedItemsForCounts = (state.content as? SubscriptionsContent.Feed)?.page?.items.orEmpty()
        val hideShortsForCounts = com.hhst.youtubelite.ui.design.LocalHideShorts.current
        val newCounts = remember(feedItemsForCounts, hideShortsForCounts, state.windowEnabled, state.windowDays,
            state.watchedIds, state.hiddenSections, state.snoozedChannels, state.hiddenVideoIds, state.blockedChannels,
            state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) {
            feedItemsForCounts
                .filterNot { hideShortsForCounts && it.short }
                .filter { !state.windowEnabled || state.windowDays <= 0 || withinWindow(it, state.windowDays) }
                .filter { it.id !in state.watchedIds }
                .filter { it.channelId !in state.snoozedChannels }
                .filter { "${it.channelId}/${sectionOf(it).key}" !in state.hiddenSections }
                // Mod.20: hidden / blocked videos carry no badge either.
                .filter { it.id !in state.hiddenVideoIds }
                .filter { it.channelId !in state.blockedChannels }
                .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
                .groupingBy { it.channelId }.eachCount()
        }
        val showingChannels = state.overlay == SubscriptionsOverlay.Channels
        Column(Modifier.fillMaxSize().nestedScroll(headerScrollConnection).then(if (state.overlay != SubscriptionsOverlay.None && !showingChannels) Modifier.clearAndSetSemantics {} else Modifier)) {
            if (showingChannels) {
                ChannelsOverlay(pinnedFirstChannels, state.hiddenSections, state.autoDownloadChannels,
                    state.autoDownloadEnabled, state.groupOf, channelListState, onAction, Modifier.weight(1f),
                    pinnedChannels = state.pinnedChannels, snoozedChannels = state.snoozedChannels,
                    notifyChannels = state.notifyChannels, notifyEnabled = state.newVideoNotifyEnabled,
                    pinEnabled = state.pinChannelsEnabled, snoozeEnabled = state.snoozeEnabled,
                    blockedChannels = state.blockedChannels, blockerEnabled = state.blockerEnabled)
            } else {
                // Pinned: always full height, so the feed below never resizes.
                // Collapsing: height is the measured full height times the
                // scroll-driven fraction (see headerScrollConnection); the
                // feed slides up by exactly the consumed amount, so videos
                // never jump. The full height is only (re)measured while
                // fully expanded, so a collapsed measurement never shrinks it.
                val density = LocalDensity.current
                Column(
                    Modifier.fillMaxWidth().clipToBounds()
                        .then(if (state.headerCollapsing && headerFullHeightState.intValue > 0) Modifier.height(
                            with(density) { (headerFullHeightState.intValue * headerFractionState.floatValue).toDp() }
                        ) else Modifier)
                        .onSizeChanged { if (headerFractionState.floatValue >= 1f) headerFullHeightState.intValue = it.height }
                ) {
                    SubscriptionsTopBar(width, state.selectedChannel != null, onAction)
                    if (state.signedIn) {
                        ChannelAvatarStrip(pinnedFirstChannels, state.selectedChannel?.channelId, channelStripState, newCounts, fullyHiddenChannelIds, state.reorderEnabled, state.selectedGroup, state.groupOf, onAction, snoozedChannelIds = state.snoozedChannels.keys)
                        // The "Visit channel" pill that used to sit under
                        // the avatar strip when a channel was selected was
                        // removed at the user's request (mod.3); a channel
                        // is still opened by tapping its avatar on a video
                        // card, or from the Channels overlay.
                        if (state.selectedChannel == null) SubscriptionsChipStrip(state.selectedChip, state.chips, onAction)
                    }
                }
                RefreshableContent(value = state, refreshing = state.content == SubscriptionsContent.Loading,
                    onRefresh = { onAction(SubscriptionsAction.Retry) }, modifier = Modifier.weight(1f).fillMaxWidth(),
                    enabled = state.signedIn && state.overlay == SubscriptionsOverlay.None, contentKey = Triple(state.signedIn, state.selectedChannel?.channelId, state.selectedChip), tag = "subscriptions-refresh",
                    canPull = { if (state.feedLayout == 0) !gridState.canScrollBackward else !listState.canScrollBackward }) { state ->
                    val verification = state.verification
                    when (val content = state.content) {
                    SubscriptionsContent.Loading -> LibrarySkeleton("subscriptions-skeleton")
                    SubscriptionsContent.Failed -> if (verification != null) VerificationCard(
                        verification,
                        onVerify = { onAction(SubscriptionsAction.OpenVerification(verification.challengeUrl)) },
                        onDismiss = { onAction(SubscriptionsAction.DismissVerification) },
                        modifier = Modifier.testTag("subscriptions-verification"),
                    ) else SubscriptionsError { onAction(SubscriptionsAction.Retry) }
                    is SubscriptionsContent.SignedOut -> LibraryMessageCard(
                        content.prompt.title, content.prompt.message, "subscriptions-signed-out",
                    ) { PillButton(content.prompt.action) { onAction(SubscriptionsAction.SignIn) } }
                    is SubscriptionsContent.Feed -> SubscriptionsFeed(content, width, gridState, listState, state.verification, onAction, state, fullyHiddenChannelIds)
                    }
                }
            }
            MainNavigationBar("main", state.signedIn, null, selected = MainTab.Subscriptions) { tab -> onAction(SubscriptionsAction.Destination(tab)) }
        }
        // mod.65 suggestion 42: immediate undo bar after a card swipe.
        SwipeUndoState.pending?.let { (videoId, actionIndex, slotIndex) ->
            val stamp = SwipeUndoState.stamp
            LaunchedEffect(stamp) {
                kotlinx.coroutines.delay(6_000)
                if (SwipeUndoState.stamp == stamp) SwipeUndoState.pending = null
            }
            val actionLabel = stringResource(swipeActionLabelRes(
                com.hhst.youtubelite.extension.SwipeCardAction.of(actionIndex)))
            Row(
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 76.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(DesignTokens.Surface)
                    .border(1.dp, DesignTokens.Link, RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("swipe-undo-bar"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppText(
                    stringResource(R.string.swipe_done, actionLabel),
                    size = 14, line = 20)
                Spacer(Modifier.width(16.dp))
                AppText(
                    stringResource(R.string.swipe_undo),
                    Modifier.clickable {
                        onAction(SubscriptionsAction.UndoSwipe(videoId, actionIndex, slotIndex))
                        SwipeUndoState.pending = null
                    }.padding(horizontal = 8.dp, vertical = 4.dp),
                    size = 14, line = 20, weight = FontWeight.Bold,
                    color = DesignTokens.Link)
            }
        }
        // Long-press sheet (mod.16): Watch Later / big thumbnail / mark
        // watched for the video that was long-pressed.
        state.longPressVideoId?.let { videoId ->
            val video = (state.content as? SubscriptionsContent.Feed)?.page?.items?.firstOrNull { it.id == videoId }
            if (video != null) LongPressVideoSheet(video, watched = videoId in state.watchedIds,
                watchedEnabled = state.watchedEnabled, onAction = onAction,
                blockerEnabled = state.blockerEnabled,
                onDismiss = { onAction(SubscriptionsAction.CloseLongPressMenu) })
        }
        // Big thumbnail (mod.16): the video whose thumbnail was opened
        // from the long-press sheet, shown enlarged.
        state.thumbnailVideoId?.let { videoId ->
            val video = (state.content as? SubscriptionsContent.Feed)?.page?.items?.firstOrNull { it.id == videoId }
            if (video != null) ThumbnailDialog(video, onDismiss = { onAction(SubscriptionsAction.CloseThumbnail) })
        }
    }
}

@Composable
private fun SubscriptionsTopBar(width: Float, selectedChannel: Boolean, onAction: (SubscriptionsAction) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = DesignTokens.TopBarHeight).testTag("subscriptions-topbar"), verticalAlignment = Alignment.CenterVertically) {
        if (selectedChannel) AppIconButton(AppIcon.Back, stringResource(R.string.a11y_back),
            modifier = Modifier.testTag("subscriptions-back-to-all")) { onAction(SubscriptionsAction.SelectChannel(null)) }
        else Box(Modifier.width(if (width < 600f) 53.dp else 48.dp).height(DesignTokens.TopBarHeight)
            .clickable(role = Role.Button) { onAction(SubscriptionsAction.Destination(MainTab.Home)) }, contentAlignment = Alignment.Center) {
            LitubeMark(Modifier.size(24.dp))
        }
        AppText(stringResource(R.string.subscriptions_title), Modifier.weight(1f).testTag("subscriptions-title"), size = 20, line = 28,
            weight = FontWeight.Bold, maxLines = 1)
        AppIconButton(AppIcon.Search, stringResource(R.string.a11y_search_youtube)) { onAction(SubscriptionsAction.OpenSearch) }
    }
}

@Composable
private fun SubscriptionsChipStrip(selected: SubscriptionsChip, chips: List<SubscriptionsChip>, onAction: (SubscriptionsAction) -> Unit) {
    LazyRow(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("subscriptions-chips"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
        listItems(chips) { chip ->
            Box(Modifier.widthIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                .background(if (chip == selected) DesignTokens.Ink else DesignTokens.Surface)
                .clickable(role = Role.Tab) { onAction(SubscriptionsAction.SelectChip(chip)) }
                .padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                AppText(stringResource(chip.labelResource), size = 14, line = 20, weight = FontWeight.Medium,
                    color = if (chip == selected) DesignTokens.Background else DesignTokens.Ink)
            }
        }
    }
}

@Composable
private fun ChannelAvatarStrip(channels: SubscriptionsChannels, selectedChannelId: String?, listState: LazyListState,
    newCounts: Map<String, Int>, fullyHiddenChannelIds: Set<String>, reorderEnabled: Boolean,
    selectedGroup: String? = null, groupOf: Map<String, String> = emptyMap(),
    onAction: (SubscriptionsAction) -> Unit, snoozedChannelIds: Set<String> = emptySet()) {
    val allDescription = stringResource(R.string.all_subscriptions)
    // Drag reorder (mod.16): the dragged avatar follows the finger
    // (translation + a slight lift) while the strip order stays put —
    // the channel is moved only on release, at the index under the
    // finger, so no live-reorder offset math can desync the strip.
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    // Mod.23 fix: the strip is laid out from the right edge in Arabic, so a
    // physical drag to the right is a NEGATIVE move along the list's offset
    // axis. Reading the direction here is what makes the avatar land where
    // the finger is instead of on the opposite side.
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edgeBand = with(density) { 56.dp.toPx() }
    val scrollStep = with(density) { 16.dp.toPx() }
    // Mod.23: while a channel is being dragged, the strip scrolls on its own
    // once the finger reaches either end, so long channel lists are reachable.
    androidx.compose.runtime.LaunchedEffect(draggingId) {
        val id = draggingId ?: return@LaunchedEffect
        while (true) {
            val info = listState.layoutInfo
            val dragged = info.visibleItemsInfo.firstOrNull { it.key == id }
            if (dragged != null) {
                val delta = if (rtl) -dragOffsetX else dragOffsetX
                val center = dragged.offset + dragged.size / 2f + delta
                val step = when {
                    center < info.viewportStartOffset + edgeBand -> -scrollStep
                    center > info.viewportEndOffset - edgeBand -> scrollStep
                    else -> 0f
                }
                if (step != 0f) listState.scrollBy(step)
            }
            kotlinx.coroutines.delay(16)
        }
    }
    Row(Modifier.fillMaxWidth().testTag("subscriptions-channels"), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f), state = listState,
            verticalAlignment = Alignment.Top, contentPadding = PaddingValues(start = 8.dp, top = 8.dp, bottom = 8.dp)) {
            when (channels) {
                // Fully hidden channels (mod.7) have no avatar here at all.
                // (mod.17) A selected group narrows the strip to that
                // group's channels, matching the feed filter below.
                // (mod.18) Snoozed channels have no avatar either, until
                // their snooze expires (or is ended from the overlay).
                is SubscriptionsChannels.Ready -> listItems(channels.channels.filter {
                    it.channelId !in fullyHiddenChannelIds &&
                        it.channelId !in snoozedChannelIds &&
                        (selectedGroup == null || groupOf[it.channelId] == selectedGroup)
                }, key = { it.channelId }) { channel ->
                    val isSelected = channel.channelId == selectedChannelId
                    val description = if (channel.hasNewContent) stringResource(R.string.subscription_new_activity, channel.name) else channel.name
                    val dragging = channel.channelId == draggingId
                    Column(Modifier.animateItem().width(80.dp).clickable(role = Role.Tab) {
                        onAction(SubscriptionsAction.SelectChannel(channel.channelId))
                    }.semantics(mergeDescendants = true) { contentDescription = description; selected = isSelected }
                        .testTag("subs-strip-${channel.channelId}")
                        .graphicsLayer {
                            // Mod.23: the dragged avatar rises and grows so the
                            // lift is unmistakable; the rest of the strip glides
                            // into place (animateItem above) instead of jumping.
                            translationX = if (dragging) dragOffsetX else 0f
                            translationY = if (dragging) -8.dp.toPx() else 0f
                            val scale = if (dragging) 1.14f else 1f
                            scaleX = scale
                            scaleY = scale
                        }
                        .zIndex(if (dragging) 1f else 0f)
                        .pointerInput(channel.channelId, reorderEnabled) {
                            if (!reorderEnabled) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = { draggingId = channel.channelId; dragOffsetX = 0f },
                                onDragCancel = { draggingId = null; dragOffsetX = 0f },
                                onDragEnd = {
                                    val id = draggingId
                                    val offset = dragOffsetX
                                    draggingId = null
                                    dragOffsetX = 0f
                                    if (id != null) dropTargetIndex(listState, id, offset, rtl)?.let { target ->
                                        onAction(SubscriptionsAction.MoveChannel(id, target))
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragOffsetX += dragAmount.x
                                },
                            )
                        }, horizontalAlignment = Alignment.CenterHorizontally) {
                        SubscriptionAvatar(channel, 64.dp, "subs-new-${channel.channelId}", isSelected,
                            newCount = newCounts[channel.channelId] ?: 0)
                        AppText(channel.name, Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp), size = 12, line = 16,
                            weight = if (isSelected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                    }
                }
                SubscriptionsChannels.Loading -> items(4) {
                    Column(Modifier.width(80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(64.dp).background(DesignTokens.Ghost, CircleShape))
                        Box(Modifier.padding(top = 8.dp).size(48.dp, 12.dp).background(DesignTokens.Ghost, RoundedCornerShape(4.dp)))
                    }
                }
                SubscriptionsChannels.Failed -> item {
                    AppText(stringResource(R.string.retry), Modifier.padding(16.dp).clickable {
                        onAction(SubscriptionsAction.RetryChannels)
                    }, color = DesignTokens.Link)
                }
            }
        }
        Box(Modifier.width(56.dp).heightIn(min = 64.dp).clickable(role = Role.Button) {
                onAction(SubscriptionsAction.ShowChannels)
            }.testTag("subscriptions-manage").semantics { contentDescription = allDescription }, contentAlignment = Alignment.Center) {
            AppText(stringResource(R.string.download_filter_all), size = 14, line = 20,
                color = DesignTokens.Link, weight = FontWeight.Medium)
        }
    }
}

/** Drag reorder (mod.16): the strip index under the dragged avatar's
 *  centre. Offsets come from the strip's layout info, so they are in
 *  the same coordinates as the accumulated drag offset. A centre past
 *  the last visible item drops at the end, before the first at the
 *  start. */
private fun dropTargetIndex(listState: LazyListState, draggingId: String, dragOffsetX: Float, rtl: Boolean): Int? {
    val infos = listState.layoutInfo.visibleItemsInfo
    if (infos.isEmpty()) return null
    val dragged = infos.firstOrNull { it.key == draggingId } ?: return null
    // RTL strips lay items out from the right edge, so a physical drag to the
    // right (positive x) is a negative move along the list's offset axis.
    val delta = if (rtl) -dragOffsetX else dragOffsetX
    val center = dragged.offset + dragged.size / 2 + delta.toInt()
    // The dragged row is skipped: a drag that ends over itself changes nothing.
    val target = infos.firstOrNull {
        it.index != dragged.index && center in it.offset..(it.offset + it.size)
    }
    if (target != null) return target.index
    val last = infos.last()
    val first = infos.first()
    return when {
        center > last.offset + last.size -> last.index
        center < first.offset -> first.index
        else -> null
    }
}

@Composable
private fun SubscriptionAvatar(channel: SubscribedChannel, size: androidx.compose.ui.unit.Dp, badgeTag: String, selected: Boolean = false,
    newCount: Int = 0) {
    Box(Modifier.size(size)) {
        Box(Modifier.fillMaxSize().then(if (selected) Modifier.border(2.dp, DesignTokens.Ink, CircleShape).padding(4.dp) else Modifier)
            .clip(CircleShape)) { SubscriptionsArtwork(channel.avatar, Modifier.fillMaxSize()) }
        // New-video count badge (mod.3): the number of unwatched videos
        // in the loaded feed for this channel. Falls back to the old dot
        // when the server flags new activity but no unwatched item is
        // loaded for the channel.
        if (newCount > 0) {
            Box(Modifier.align(Alignment.BottomEnd).sizeIn(minWidth = 16.dp, minHeight = 16.dp)
                .background(DesignTokens.Link, RoundedCornerShape(8.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center) {
                AppText(if (newCount > 99) "99+" else "$newCount", size = 10, line = 12,
                    weight = FontWeight.Bold, color = Color.White)
            }
        } else if (channel.hasNewContent) {
            Box(Modifier.align(Alignment.BottomEnd).size(12.dp)
                .background(DesignTokens.Background, CircleShape).padding(2.dp)
                .background(DesignTokens.Link, CircleShape).testTag(badgeTag))
        }
    }
}

@Composable
private fun SubscriptionsFeed(content: SubscriptionsContent.Feed, width: Float,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState, listState: LazyListState,
    verification: com.hhst.youtubelite.core.VerificationRequired?, onAction: (SubscriptionsAction) -> Unit, state: SubscriptionsUiState,
    fullyHiddenChannelIds: Set<String>) {
    val compact = width < 600f
    val hidden = com.hhst.youtubelite.ui.design.LocalHideShorts.current
    val query = state.searchQuery.trim().lowercase()
    val visibleItems = remember(content.page.items, hidden, state.windowEnabled, state.windowDays,
        state.hideWatchedEnabled, state.watchedIds, query, fullyHiddenChannelIds, state.selectedGroup, state.groupOf,
        state.snoozedChannels, state.durationFilter, state.oldestFirst, state.hiddenVideoIds, state.blockedChannels,
        state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) {
        val filtered = content.page.items.filter { it.channelId !in fullyHiddenChannelIds }
            .filter { it.channelId !in state.snoozedChannels }
            .filter { state.selectedGroup == null || state.groupOf[it.channelId] == state.selectedGroup }
            .filterNot { hidden && it.short }
            .filter { !state.windowEnabled || state.windowDays <= 0 || withinWindow(it, state.windowDays) }
            .filter { !state.hideWatchedEnabled || it.id !in state.watchedIds }
            .filter { query.isEmpty() || it.title.lowercase().contains(query) || it.author.lowercase().contains(query) }
            // Duration filter (mod.18): live videos bypass it (no fixed
            // length) and so do videos with an unparsable duration.
            .filter { state.durationFilter == null || durationFilterOf(it) == null || durationFilterOf(it) == state.durationFilter }
            // Hidden videos (mod.20 item 3): hidden from the feed
            // without being marked read — every layout and every
            // filter reads visibleItems, so one exclusion covers all.
            .filter { it.id !in state.hiddenVideoIds }
            // Video blocker (mod.20 item 9): a blocked channel's videos
            // vanish, as do videos matching an auto-block rule
            // (keyword, low views, title language).
            .filter { it.channelId !in state.blockedChannels }
            .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
        // Oldest-first (mod.18): the feed is newest-first by default;
        // this reverses the loaded items by publication age, unknown-age
        // videos last. Only the loaded items are sorted (Load all loads
        // the whole window first, as before).
        if (state.oldestFirst) filtered.sortedWith(compareByDescending { publishedDaysAgo(it) ?: Int.MIN_VALUE })
        else filtered
    }
    // Chronological feed (mod.27): the combined feed becomes one list across
    // every channel sorted by publish date, like YouTube, instead of being
    // grouped per channel. A selected channel keeps its Videos / Shorts /
    // Playlists sections, and the window plus every other filter above still
    // apply - this only changes the order (and drops the channel headers).
    val chronological = state.chronologicalFeed && state.selectedChannel == null
    val feedItems = remember(visibleItems, chronological, state.oldestFirst) {
        if (!chronological) visibleItems
        else if (state.oldestFirst) visibleItems.sortedByDescending { publishedDaysAgo(it) ?: Int.MIN_VALUE }
        else visibleItems.sortedBy { publishedDaysAgo(it) ?: Int.MAX_VALUE }
    }
    // What the List / Large-cards layouts show: the section filter and
    // per-section hides apply there too, mirroring the sectioned grid.
    val layoutItems = remember(feedItems, state.sectionsEnabled, state.sectionFilter, state.hiddenSections, chronological) {
        if (!state.sectionsEnabled || chronological) feedItems
        else feedItems.filter { item ->
            (state.sectionFilter == null || sectionOf(item) == state.sectionFilter) &&
                "${item.channelId}/${sectionOf(item).key}" !in state.hiddenSections
        }
    }
    // Load-all progress (mod.10): count only the videos inside the
    // selected window, not every raw item loaded — the chain used to
    // report 523 loaded videos for a 30-day window that shows 40.
    val windowFilteredCount = remember(content.page.items, state.windowEnabled, state.windowDays) {
        content.page.items.count { !state.windowEnabled || state.windowDays <= 0 || withinWindow(it, state.windowDays) }
    }
    // Auto pagination is OFF (mod.4): the feed used to fetch the next
    // page by itself when the user scrolled near the end, which burned
    // mobile data. The initial load still happens automatically, and a
    // filtered page that comes back empty still continues past empty
    // pages (that is part of the initial load) — but scrolling down
    // never fetches more on its own. More videos load only on a manual
    // pull-to-refresh from the top, or the manual Load more / retry
    // buttons. So there is no near-end trigger here any more.
    var customWindowDialog by remember { mutableStateOf(false) }
    // Bulk mark-as-watched (mod.18): the menu pill above opens the
    // three-way menu; the date-range choice opens the date dialog.
    var markWatchedMenu by remember { mutableStateOf(false) }
    var dateRangeDialog by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        verification?.let { challenge ->
            VerificationBanner(challenge,
                onVerify = { onAction(SubscriptionsAction.OpenVerification(challenge.challengeUrl)) },
                onDismiss = { onAction(SubscriptionsAction.DismissVerification) },
                modifier = Modifier.padding(start = SubscriptionsLayout.outerPadding(width).dp, end = SubscriptionsLayout.outerPadding(width).dp, top = 8.dp).testTag("subscriptions-verification-banner"))
        }
        // Header (mod.11): two rows instead of four. Row 1 is a toolbar:
        // the search box plus the Load-all button inline next to it (while
        // a chain runs, the button's slot becomes the slim progress
        // indicator). Row 2 is one horizontally scrollable filter bar: the
        // Mod settings pill up front, then the window chips, then the
        // section filter, separated by thin dividers. The "Last N days"
        // label is gone — the selected window chip already shows it.
        // Total header height is roughly half what it was, so the first
        // video is visible without scrolling.
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SubscriptionsSearchField(state.searchQuery, onAction, Modifier.weight(1f))
            // Load all (mod.8): one tap loads every remaining page of the
            // current view — the whole selected window at once. It sits
            // here in the toolbar row, always visible without scrolling.
            // It only displays videos; it never downloads anything. While
            // a chain is running its slot shows the slim progress
            // indicator (small spinner + loaded count, mod.9); once the
            // last page is loaded (nextKey == null) it disappears; while a
            // single page is loading it hides (the footer spinner shows
            // that load). Hidden entirely when its toggle is off.
            if (state.loadAllEnabled) {
                when {
                    // Load all running (mod.9): the already-loaded videos
                    // stay visible below while the chain keeps appending
                    // pages in the background (progressive Load all).
                    state.loadAllActive -> Row(
                        Modifier.testTag("subscriptions-load-all-loading"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = DesignTokens.Secondary, strokeWidth = 2.dp)
                        AppText(stringResource(R.string.subs_loading_all, windowFilteredCount),
                            size = 12, line = 16, color = DesignTokens.Secondary, maxLines = 1)
                    }
                    content.append == AppendState.Idle && content.page.nextKey != null && content.page.items.isNotEmpty() -> Box(
                        Modifier.testTag("subscriptions-load-all"), contentAlignment = Alignment.Center,
                    ) {
                        PillButton(stringResource(R.string.subs_load_all)) { onAction(SubscriptionsAction.LoadAll) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = SubscriptionsLayout.outerPadding(width).dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModSettingsPill(onAction)
            // Mark as watched (mod.18): one pill opens the bulk menu —
            // mark all visible, mark by date range, or select videos.
            // Hidden when its toggle is off.
            if (state.markWatchedEnabled) {
                FilterDivider()
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(DesignTokens.Surface)
                    .clickable(role = Role.Button) { markWatchedMenu = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp).testTag("subscriptions-mark-watched"),
                    contentAlignment = Alignment.Center) {
                    AppText(stringResource(R.string.subs_mark_watched), size = 13, line = 18,
                        weight = FontWeight.Medium, color = DesignTokens.Link)
                }
            }
            if (state.windowEnabled) {
                FilterDivider()
                // Custom window (mod.4): last chip. When the stored window
                // is not one of the presets it IS the custom value, so the
                // chip shows its number (e.g. "45d"); otherwise it reads
                // "Custom" and opens the number dialog. The same dialog is
                // offered in Settings (Window length). Works in all three
                // pill designs and all three feed layouts — ModPillRow
                // just renders one more item.
                val standardDays = listOf(0, 3, 7, 14, 30)
                val isCustomWindow = state.windowDays !in standardDays
                ModPillRow(
                    items = standardDays.map { days ->
                        PillItem(label = if (days == 0) stringResource(R.string.subs_window_all) else "${days}d", selected = days == state.windowDays) {
                            onAction(SubscriptionsAction.SetWindowDays(days, state.selectedChannel?.channelId))
                        }
                    } + PillItem(
                        label = if (isCustomWindow) "${state.windowDays}d" else stringResource(R.string.subs_window_custom),
                        selected = isCustomWindow,
                    ) { customWindowDialog = true },
                    design = state.pillDesign)
            }
            // Mod.27: the section filter belongs to the grouped feed; the
            // chronological feed has no sections, so its pill row is hidden.
            if (state.sectionsEnabled && !chronological) {
                FilterDivider()
                ModPillRow(
                    items = listOf<SubsSection?>(null, SubsSection.VIDEOS, SubsSection.SHORTS, SubsSection.PLAYLISTS).map { section ->
                        PillItem(label = section?.let { stringResource(it.labelRes) } ?: stringResource(R.string.subs_window_all), selected = state.sectionFilter == section) {
                            onAction(SubscriptionsAction.SetSectionFilter(section))
                        }
                    },
                    design = state.pillDesign,
                    modifier = Modifier.testTag("subscriptions-section-filter"))
            }
            // Duration filter (mod.18): short < 4 min, medium 4–20 min,
            // long > 20 min. Live videos bypass it (no fixed length).
            if (state.durationFilterEnabled) {
                FilterDivider()
                val durationAllLabel = stringResource(R.string.subs_window_all)
                val durationShortLabel = stringResource(R.string.subs_duration_short)
                val durationMediumLabel = stringResource(R.string.subs_duration_medium)
                val durationLongLabel = stringResource(R.string.subs_duration_long)
                ModPillRow(
                    items = listOf<SubsDurationFilter?>(null, SubsDurationFilter.SHORT, SubsDurationFilter.MEDIUM, SubsDurationFilter.LONG).map { filter ->
                        PillItem(label = when (filter) {
                            null -> durationAllLabel
                            SubsDurationFilter.SHORT -> durationShortLabel
                            SubsDurationFilter.MEDIUM -> durationMediumLabel
                            SubsDurationFilter.LONG -> durationLongLabel
                        }, selected = state.durationFilter == filter) {
                            onAction(SubscriptionsAction.SetDurationFilter(filter))
                        }
                    },
                    design = state.pillDesign,
                    modifier = Modifier.testTag("subscriptions-duration-filter"))
            }
            // Oldest-first (mod.18): one toggle pill — selected means
            // the feed shows the oldest videos first; the default order
            // stays newest-first.
            if (state.oldestFirstEnabled) {
                FilterDivider()
                Box(Modifier.clip(RoundedCornerShape(12.dp))
                    .background(if (state.oldestFirst) DesignTokens.Ink else DesignTokens.Surface)
                    .clickable(role = Role.Button) { onAction(SubscriptionsAction.SetOldestFirst(!state.oldestFirst)) }
                    .padding(horizontal = 12.dp, vertical = 8.dp).testTag("subscriptions-oldest-first"),
                    contentAlignment = Alignment.Center) {
                    AppText(stringResource(R.string.subs_oldest_first), size = 13, line = 18,
                        weight = FontWeight.Medium,
                        color = if (state.oldestFirst) DesignTokens.Background else DesignTokens.Ink)
                }
            }
        }
        // Channel groups (mod.17): one tap filters the whole feed (and
        // the avatar strip) to a single group; "All groups" shows
        // everything, including channels in no group. Only shown while
        // the toggle is on and at least one group exists.
        if (state.groupsEnabled && state.channelGroups.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = SubscriptionsLayout.outerPadding(width).dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModPillRow(
                    items = listOf(PillItem(label = stringResource(R.string.subs_group_all), selected = state.selectedGroup == null) {
                        onAction(SubscriptionsAction.SelectGroup(null))
                    }) + state.channelGroups.map { group ->
                        PillItem(label = group, selected = state.selectedGroup == group) {
                            onAction(SubscriptionsAction.SelectGroup(group))
                        }
                    },
                    design = state.pillDesign,
                    modifier = Modifier.testTag("subscriptions-group-filter"))
            }
        }
        // Download all for a group (mod.20 item 8): one batch download
        // of every unwatched video of every channel in the selected
        // group. Shown only while a named group is selected — "All
        // groups" has no single group to download. The per-channel
        // "Download all" on each Videos section header is untouched.
        val selectedGroup = state.selectedGroup
        if (state.groupsEnabled && selectedGroup != null) {
            Row(Modifier.fillMaxWidth()
                .padding(horizontal = SubscriptionsLayout.outerPadding(width).dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AppText(stringResource(R.string.subs_download_all_group, selectedGroup),
                    Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                        onAction(SubscriptionsAction.DownloadAllGroupUnwatched(selectedGroup))
                    }.padding(horizontal = 12.dp, vertical = 6.dp).testTag("subscriptions-download-all-group"),
                    size = 14, line = 20, color = DesignTokens.Link)
            }
        }
        // Multi-select bar (mod.18 item 1b): while selection mode is
        // on, taps on videos select them instead of opening them
        // (long-press still opens the Watch Later sheet). The bar shows
        // how many are selected, marks them watched, or leaves the mode.
        if (state.selectionMode) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppText(stringResource(R.string.subs_selected_count, state.selectedVideoIds.size),
                    Modifier.weight(1f), size = 13, line = 18, weight = FontWeight.Medium)
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(DesignTokens.Surface)
                    .clickable(role = Role.Button) {
                        // Mod.23: with nothing selected this marks the whole
                        // current feed instead of doing nothing.
                        onAction(SubscriptionsAction.MarkVideosWatched(
                            state.selectedVideoIds.toList().ifEmpty { visibleItems.map { it.id } }))
                    }.padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center) {
                    AppText(stringResource(R.string.subs_mark_watched), size = 13, line = 18,
                        weight = FontWeight.Medium, color = DesignTokens.Link)
                }
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(DesignTokens.Surface)
                    .clickable(role = Role.Button) { onAction(SubscriptionsAction.SetSelectionMode(false)) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center) {
                    AppText(stringResource(R.string.cancel), size = 13, line = 18,
                        weight = FontWeight.Medium, color = DesignTokens.Link)
                }
            }
        }
        // Bulk mark-as-watched menu (mod.18 item 1): mark all visible
        // videos, mark by date range, or enter multi-select mode.
        if (markWatchedMenu) {
            MenuBottomSheet(
                items = listOf(
                    MenuSheetItem(AppIcon.Check, stringResource(R.string.subs_mark_all_visible)),
                    MenuSheetItem(AppIcon.Clock, stringResource(R.string.subs_mark_by_date)),
                    MenuSheetItem(AppIcon.Add, stringResource(R.string.subs_mark_select)),
                ),
                onDismiss = { markWatchedMenu = false },
                onSelect = { index ->
                    markWatchedMenu = false
                    when (index) {
                        0 -> onAction(SubscriptionsAction.MarkVideosWatched(visibleItems.map { it.id }))
                        1 -> dateRangeDialog = true
                        2 -> onAction(SubscriptionsAction.SetSelectionMode(true))
                    }
                },
                paneTitle = stringResource(R.string.subs_mark_watched),
            )
        }
        if (dateRangeDialog) DateRangeDialog(
            onConfirm = { startEpochDay, endEpochDay ->
                onAction(SubscriptionsAction.MarkWatchedInRange(startEpochDay, endEpochDay))
                dateRangeDialog = false
            },
            onDismiss = { dateRangeDialog = false })
        // Unwatched count (mod.16): how many videos in the current
        // window are still unwatched. Window-filtered and hidden
        // sections excluded, but before the section filter and the
        // search text — so the number is about the window, not the
        // current filter. Hidden while the count is zero.
        if (state.unwatchedCountEnabled) {
            val unwatchedCount = remember(content.page.items, hidden, state.windowEnabled, state.windowDays,
                state.watchedIds, fullyHiddenChannelIds, state.hiddenSections, state.selectedGroup, state.groupOf,
                state.snoozedChannels, state.hiddenVideoIds, state.blockedChannels,
                state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) {
                content.page.items.filter { it.channelId !in fullyHiddenChannelIds }
                    .filter { it.channelId !in state.snoozedChannels }
                    .filter { state.selectedGroup == null || state.groupOf[it.channelId] == state.selectedGroup }
                    .filterNot { hidden && it.short }
                    .filter { !state.windowEnabled || state.windowDays <= 0 || withinWindow(it, state.windowDays) }
                    .filter { "${it.channelId}/${sectionOf(it).key}" !in state.hiddenSections }
                    // Mod.20: hidden / blocked videos are not counted.
                    .filter { it.id !in state.hiddenVideoIds }
                    .filter { it.channelId !in state.blockedChannels }
                    .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
                    .count { it.id !in state.watchedIds }
            }
            if (unwatchedCount > 0) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AppText(pluralStringResource(R.plurals.subs_unwatched_count, unwatchedCount, unwatchedCount),
                        size = 12, line = 16, color = DesignTokens.Secondary, maxLines = 1)
                }
            }
        }
        if (customWindowDialog) CustomWindowDaysDialog(
            initialDays = state.windowDays,
            onConfirm = { days ->
                onAction(SubscriptionsAction.SetWindowDays(days, state.selectedChannel?.channelId))
                customWindowDialog = false
            },
            onDismiss = { customWindowDialog = false })
        // Continue watching (mod.20 item 7): videos the user started
        // but did not finish — a saved resume position above 0 that is
        // not watched/finished. The progress comes from the same resume
        // cache the progress bar reads (the ViewModel fills
        // item.progress while either toggle is on); the bar only stores
        // mid-roll positions, so a video with a progress value is by
        // construction started-but-unfinished. The row sits at the top
        // of the feed; tapping a card opens the video, which resumes
        // from the saved position (stock REMEMBER_LAST_POSITION
        // behaviour, unchanged). Hidden / blocked videos never appear
        // here — they are already out of visibleItems.
        val continueWatching = remember(visibleItems, state.watchedIds, state.continueWatchingEnabled) {
            if (!state.continueWatchingEnabled) emptyList()
            else visibleItems.filter { it.progress != null && it.progress > 0f && it.id !in state.watchedIds }
        }
        // mod.64 (39): keep the home-screen widget snapshot fresh from
        // the same data this screen shows — first continue-watching
        // video and the unwatched count. No network here; the widget
        // refreshes on its own setting.
        val widgetContext = androidx.compose.ui.platform.LocalContext.current
        androidx.compose.runtime.LaunchedEffect(continueWatching, visibleItems, state.watchedIds) {
            if (visibleItems.isNotEmpty()) {
                val first = continueWatching.firstOrNull()
                com.hhst.youtubelite.extension.HomeWidgetSnapshot.save(
                    widgetContext,
                    first?.id.orEmpty(),
                    first?.title.orEmpty(),
                    visibleItems.count { it.id !in state.watchedIds && it.id !in state.hiddenVideoIds },
                )
            }
        }
        if (continueWatching.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                AppText(stringResource(R.string.subs_continue_watching),
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    size = 16, line = 22, weight = FontWeight.Bold)
                LazyRow(Modifier.fillMaxWidth().testTag("subscriptions-continue-watching"),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listItems(continueWatching, key = { it.id }) { item ->
                        ContinueWatchingCard(item, onAction)
                    }
                }
            }
        }
        when (state.feedLayout) {
            1 -> SubscriptionsListLayout(content, layoutItems, width, listState, state, onAction)
            2 -> SubscriptionsLargeCardsLayout(content, layoutItems, width, listState, state, onAction)
            else -> if (!state.sectionsEnabled || chronological) {
                SubscriptionsFlatGrid(content, feedItems, width, gridState, state, onAction)
            } else {
                SubscriptionsSectionedGrid(content, visibleItems, width, gridState, state, onAction, fullyHiddenChannelIds)
            }
        }
    }
}

/**
 * One card in the Continue watching row (mod.20 item 7): thumbnail
 * with the same red progress bar as the feed cards, title and
 * channel. A tap opens the video — the player resumes from the saved
 * position by itself (stock behaviour); the card only opens it.
 */
@Composable
private fun ContinueWatchingCard(item: FeedItem.Video, onAction: (SubscriptionsAction) -> Unit) {
    Column(Modifier.width(180.dp).clickable(role = Role.Button) {
        com.hhst.youtubelite.watch.domain.WatchProvisionalStore.put(item.toProvisional())
        onAction(SubscriptionsAction.OpenVideo(item.id))
    }.testTag("subs-continue-${item.id}")) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(12.dp))) {
            VideoArtwork(item.id, item.artwork, Modifier.fillMaxSize())
            if (item.duration.isNotBlank()) {
                Box(Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp)) {
                    AppText(item.duration, size = 12, line = 16, weight = FontWeight.Medium, color = Color.White)
                }
            }
            // Same red bar as the feed cards, from the same saved position.
            item.progress?.let { progress ->
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.Black.copy(alpha = 0.5f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(DesignTokens.Red))
                }
            }
        }
        AppText(rememberDeArrowTitle(item.id, item.title), Modifier.padding(top = 6.dp),
            size = 13, line = 18, weight = FontWeight.Medium, maxLines = 2)
        AppText(item.author, Modifier.padding(top = 2.dp), size = 12, line = 16,
            color = DesignTokens.Secondary, maxLines = 1)
    }
}

/** One chip in a pill row: label, selected state, tap action. */
private data class PillItem(val label: String, val selected: Boolean, val onClick: () -> Unit)

/**
 * The two pill rows (window chips + section filter) in one of three
 * designs, chosen in Settings (Mod additions): 0 = Pills (the original
 * separate rounded boxes), 1 = Segmented (one connected bar, the
 * selected segment filled), 2 = Compact (plain text, the selected item
 * bold, link-coloured and underlined).
 */
@Composable
private fun ModPillRow(items: List<PillItem>, design: Int, modifier: Modifier = Modifier) {
    when (design) {
        1 -> Row(modifier.clip(RoundedCornerShape(12.dp)).background(DesignTokens.Surface)
            .padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEach { item ->
                Box(Modifier.clip(RoundedCornerShape(10.dp))
                    .background(if (item.selected) DesignTokens.Ink else Color.Transparent)
                    .clickable(role = Role.Button, onClick = item.onClick)
                    .padding(horizontal = 10.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                    AppText(item.label, size = 12, line = 16,
                        color = if (item.selected) DesignTokens.Background else DesignTokens.Ink)
                }
            }
        }
        2 -> Row(modifier, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items.forEach { item ->
                Column(Modifier.clickable(role = Role.Button, onClick = item.onClick)
                    .padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    AppText(item.label, size = 12, line = 16,
                        weight = if (item.selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (item.selected) DesignTokens.Link else DesignTokens.Secondary)
                    Box(Modifier.fillMaxWidth().height(2.dp)
                        .background(if (item.selected) DesignTokens.Link else Color.Transparent))
                }
            }
        }
        else -> Row(modifier, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items.forEach { item ->
                Box(Modifier.clip(RoundedCornerShape(12.dp))
                    .background(if (item.selected) DesignTokens.Ink else DesignTokens.Surface)
                    .clickable(role = Role.Button, onClick = item.onClick)
                    .padding(horizontal = 10.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                    AppText(item.label, size = 12, line = 16,
                        color = if (item.selected) DesignTokens.Background else DesignTokens.Ink)
                }
            }
        }
    }
}

/**
 * In-feed search box (mod.3): filters the loaded feed by video title
 * or channel name, live as you type. Session-only. (mod.11) The "Mod
 * settings" button moved out of this row into the filter bar below, so
 * this is now just the search field — it takes a modifier so the
 * toolbar row can give it the remaining width next to the Load-all
 * button.
 */
@Composable
private fun SubscriptionsSearchField(query: String, onAction: (SubscriptionsAction) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier
        .clip(RoundedCornerShape(12.dp)).background(DesignTokens.Surface)
        .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AppIcon(AppIcon.Search, Modifier.size(20.dp), color = DesignTokens.Secondary)
        androidx.compose.foundation.text.BasicTextField(query, { onAction(SubscriptionsAction.SetSearchQuery(it)) },
            Modifier.weight(1f).padding(horizontal = 8.dp).testTag("subscriptions-search-input"),
            textStyle = DesignTokens.text(14, 20), singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    if (query.isEmpty()) AppText(stringResource(R.string.subs_search_subscriptions),
                        size = 14, line = 20, color = DesignTokens.Secondary)
                    field()
                }
            })
        if (query.isNotEmpty()) AppIconButton(AppIcon.Close, stringResource(R.string.a11y_clear_channel_query),
            diameter = 36.dp) { onAction(SubscriptionsAction.SetSearchQuery("")) }
    }
}

/**
 * "Mod settings" pill (mod.4): one tap to the dedicated Mod additions
 * page. (mod.11) It moved from the search row into the filter bar, up
 * front, so the toolbar row has room for the Load-all button next to
 * the search box.
 */
@Composable
private fun ModSettingsPill(onAction: (SubscriptionsAction) -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(DesignTokens.Surface)
        .clickable(role = Role.Button) { onAction(SubscriptionsAction.OpenModSettings) }
        .padding(horizontal = 12.dp, vertical = 8.dp).testTag("subscriptions-mod-settings"),
        contentAlignment = Alignment.Center) {
        AppText(stringResource(R.string.subs_open_mod_settings), size = 13, line = 18,
            weight = FontWeight.Medium, color = DesignTokens.Link)
    }
}

/** Thin vertical divider between the groups in the filter bar (mod.11). */
@Composable
private fun FilterDivider() {
    Box(Modifier.width(1.dp).height(20.dp).background(DesignTokens.Secondary.copy(alpha = 0.35f)))
}

/**
 * Date-range dialog (mod.18 item 1c): two dates (DD/MM/YYYY) marking
 * every video published inside the range as watched. The range is
 * inclusive on both ends; a video with unknown age has no date and is
 * never marked (the ViewModel skips it). Dates are plain text fields —
 * no date-picker dependency — validated before confirm is enabled.
 */
@Composable
private fun DateRangeDialog(onConfirm: (Long, Long) -> Unit, onDismiss: () -> Unit) {
    val formatter = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy") }
    var startText by remember { mutableStateOf("") }
    var endText by remember { mutableStateOf("") }
    fun parse(text: String): LocalDate? = runCatching { LocalDate.parse(text, formatter) }.getOrNull()
    val start = parse(startText)
    val end = parse(endText)
    val valid = start != null && end != null && !start.isAfter(end)
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(R.string.subs_date_range_title), size = 16, line = 22, weight = FontWeight.Medium) },
        text = {
            Column {
                AppText(stringResource(R.string.subs_date_range_hint), size = 14, line = 20, color = DesignTokens.Secondary)
                Spacer(Modifier.height(12.dp))
                BasicTextField(startText, { next -> startText = next.filter { it.isDigit() || it == '/' }.take(10) },
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(DesignTokens.Surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp).testTag("subs-date-range-start"),
                    textStyle = DesignTokens.text(16, 22), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    decorationBox = { field ->
                        Box(Modifier.fillMaxWidth()) {
                            if (startText.isEmpty()) AppText(stringResource(R.string.subs_date_range_start), size = 16, line = 22, color = DesignTokens.Secondary)
                            field()
                        }
                    })
                Spacer(Modifier.height(8.dp))
                BasicTextField(endText, { next -> endText = next.filter { it.isDigit() || it == '/' }.take(10) },
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(DesignTokens.Surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp).testTag("subs-date-range-end"),
                    textStyle = DesignTokens.text(16, 22), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    decorationBox = { field ->
                        Box(Modifier.fillMaxWidth()) {
                            if (endText.isEmpty()) AppText(stringResource(R.string.subs_date_range_end), size = 16, line = 22, color = DesignTokens.Secondary)
                            field()
                        }
                    })
                if ((startText.isNotEmpty() || endText.isNotEmpty()) && !valid) {
                    AppText(stringResource(R.string.subs_date_range_invalid), Modifier.padding(top = 8.dp),
                        size = 12, line = 16, color = DesignTokens.Red)
                }
            }
        },
        confirmButton = {
            AppTextButton(onClick = { if (valid) onConfirm(start!!.toEpochDay(), end!!.toEpochDay()) }, enabled = valid) {
                AppText(stringResource(R.string.subs_mark_watched))
            }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) {
                AppText(stringResource(R.string.cancel))
            }
        })
}

/** List layout (mod.3): one video per row — small thumbnail left, title/channel/views right. */
@Composable
private fun SubscriptionsListLayout(content: SubscriptionsContent.Feed, items: List<FeedItem.Video>, width: Float,
    listState: LazyListState, state: SubscriptionsUiState, onAction: (SubscriptionsAction) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().testTag("subscriptions-feed-list"), state = listState,
        contentPadding = PaddingValues(start = SubscriptionsLayout.outerPadding(width).dp,
            end = SubscriptionsLayout.outerPadding(width).dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listItems(items, key = { it.id }, contentType = { "video" }) { item ->
            SubscriptionsListRow(item, watched = item.id in state.watchedIds,
                watchedEnabled = state.watchedEnabled, onAction = onAction, showProgress = state.progressEnabled,
                selectionMode = state.selectionMode, selected = item.id in state.selectedVideoIds)
        }
        if (items.isEmpty()) {
            item(key = "empty") { SubscriptionsEmpty(content, onAction) }
        }
        item(key = "append") { AppendFooter(content, onAction, state.loadAllActive) }
    }
}

/** Large-cards layout (mod.3): a single column of large cards with big thumbnails. */
@Composable
private fun SubscriptionsLargeCardsLayout(content: SubscriptionsContent.Feed, items: List<FeedItem.Video>, width: Float,
    listState: LazyListState, state: SubscriptionsUiState, onAction: (SubscriptionsAction) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().testTag("subscriptions-feed-cards"), state = listState,
        contentPadding = PaddingValues(start = SubscriptionsLayout.outerPadding(width).dp,
            end = SubscriptionsLayout.outerPadding(width).dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listItems(items, key = { it.id }, contentType = { "video" }) { item ->
            Box(Modifier.padding(top = 4.dp, bottom = 8.dp)) {
                SubscriptionsVideoCard(item, compact = false, watched = item.id in state.watchedIds,
                    watchedEnabled = state.watchedEnabled, onAction = onAction, showProgress = state.progressEnabled,
                    selectionMode = state.selectionMode, selected = item.id in state.selectedVideoIds)
            }
        }
        if (items.isEmpty()) {
            item(key = "empty") { SubscriptionsEmpty(content, onAction) }
        }
        item(key = "append") { AppendFooter(content, onAction, state.loadAllActive) }
    }
}

@Composable
private fun AppendFooter(content: SubscriptionsContent.Feed, onAction: (SubscriptionsAction) -> Unit,
    loadingAll: Boolean = false) {
    when (content.append) {
        AppendState.Loading -> Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) { LoadingSpinner() }
        AppendState.Failed -> RetryAppend { onAction(SubscriptionsAction.LoadNext) }
        // Manual Load more (mod.7): auto pagination is off, so when the
        // server still has another page, offer a tap-to-load button at the
        // bottom of the feed. One tap fetches one page (the same LoadNext
        // the retry path uses); it respects the active window, section
        // filter, search text and hidden sections, because those all
        // filter the loaded items. Once the last page is loaded
        // (nextKey == null) the button disappears. It is not shown for a
        // truly empty feed — the empty state above already offers Load
        // more there, after the automatic empty-page continuations.
        // Mod.30: while the whole window is being fetched, the footer shows the
        // spinner instead of a "Load more" button he would have to tap.
        AppendState.Idle -> if (loadingAll) {
            Box(Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 16.dp).testTag("subscriptions-filling-window"),
                contentAlignment = Alignment.Center) { LoadingSpinner() }
        } else if (content.page.nextKey != null && content.page.items.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 16.dp).testTag("subscriptions-load-more"), contentAlignment = Alignment.Center) {
                PillButton(stringResource(R.string.load_more)) { onAction(SubscriptionsAction.LoadNext) }
            }
        } else Spacer(Modifier.height(1.dp))
    }
}

@Composable
private fun SubscriptionsListRow(item: FeedItem.Video, watched: Boolean, watchedEnabled: Boolean,
    onAction: (SubscriptionsAction) -> Unit, showProgress: Boolean = true,
    selectionMode: Boolean = false, selected: Boolean = false) {
    Row(Modifier.fillMaxWidth().testTag("subs-list-item-${item.id}")
        .then(if (selected) Modifier.border(2.dp, DesignTokens.Link, RoundedCornerShape(8.dp)) else Modifier)
        .combinedClickable(
            onClick = {
                if (selectionMode) onAction(SubscriptionsAction.ToggleSelectVideo(item.id))
                else {
                    com.hhst.youtubelite.watch.domain.WatchProvisionalStore.put(item.toProvisional())
                    onAction(SubscriptionsAction.OpenVideo(item.id))
                }
            },
            // Long-press (mod.16): the Watch Later / thumbnail / watched
            // sheet, instead of toggling watched directly (that action is
            // the sheet's third row).
            onLongClick = { onAction(SubscriptionsAction.OpenLongPressMenu(item.id)) },
        )
        .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(128.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(8.dp))) {
            VideoArtwork(item.id, item.artwork, Modifier.fillMaxSize())
            if (watched) {
                Box(Modifier.align(Alignment.TopStart).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp)) {
                    AppText(stringResource(R.string.subs_watched_badge), size = 10, line = 12, weight = FontWeight.Medium, color = Color.White)
                }
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(4.dp)
                .background(if (item.live) DesignTokens.Red else Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp)) {
                AppText(item.duration, size = 10, line = 12, weight = FontWeight.Medium, color = Color.White)
            }
            // Watch-progress bar (mod.16): same red bar as the Home feed.
            if (showProgress) item.progress?.let { progress ->
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.Black.copy(alpha = 0.5f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(DesignTokens.Red))
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            AppText(rememberDeArrowTitle(item.id, item.title), size = 14, line = 18, weight = FontWeight.Medium, maxLines = 2)
            AppText(listOf(item.author, item.metadata).filter(String::isNotBlank).joinToString(" · "),
                Modifier.padding(top = 2.dp), size = 12, line = 16, color = DesignTokens.Secondary, maxLines = 1)
            if (watched) AppText(stringResource(R.string.subs_watched_badge), Modifier.padding(top = 2.dp), size = 12, line = 14, color = DesignTokens.Secondary)
        }
    }
}

private sealed interface SubsGridEntry {
    data class ChannelHeader(val channelId: String, val name: String) : SubsGridEntry
    data class SectionHeader(val channelId: String, val section: SubsSection, val count: Int, val hidden: Boolean) : SubsGridEntry
    data class Video(val item: FeedItem.Video) : SubsGridEntry
    data class Playlist(val playlist: com.hhst.youtubelite.playlist.domain.PlaylistSummary) : SubsGridEntry
    // Mod (mod.15): a string resource, not raw text — the entries list
    // is built inside remember(), which cannot call stringResource, so
    // the note is resolved at render time and follows the language.
    data class Note(val resId: Int) : SubsGridEntry
}

@Composable
private fun SubscriptionsFlatGrid(content: SubscriptionsContent.Feed, visibleItems: List<FeedItem.Video>, width: Float, gridState: androidx.compose.foundation.lazy.grid.LazyGridState, state: SubscriptionsUiState, onAction: (SubscriptionsAction) -> Unit) {
    val compact = width < 600f
    LazyVerticalGrid(
        columns = GridCells.Fixed(if (compact) 1 else SubscriptionsLayout.columns(width)), state = gridState,
        modifier = Modifier.fillMaxSize().testTag("subscriptions-feed"),
        contentPadding = PaddingValues(start = SubscriptionsLayout.outerPadding(width).dp, end = SubscriptionsLayout.outerPadding(width).dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.GridGap),
    ) {
        items(visibleItems, key = { it.id }, contentType = { "video" }) { item ->
            // No animateItem here (mod.9): while Load all appends pages
            // the user is scrolling — placement animations on every
            // append made scrolling freeze. Items appear without sliding.
            Box(Modifier.padding(top = if (compact) 8.dp else 12.dp, bottom = 12.dp)) {
                SubscriptionsVideoCard(item, compact = compact, watched = item.id in state.watchedIds, watchedEnabled = state.watchedEnabled, onAction = onAction, showProgress = state.progressEnabled,
                    selectionMode = state.selectionMode, selected = item.id in state.selectedVideoIds)
            }
        }
        if (visibleItems.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                SubscriptionsEmpty(content, onAction)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }, key = "append") { AppendFooter(content, onAction, state.loadAllActive) }
    }
}

@Composable
private fun SubscriptionsSectionedGrid(content: SubscriptionsContent.Feed, visibleItems: List<FeedItem.Video>, width: Float, gridState: androidx.compose.foundation.lazy.grid.LazyGridState, state: SubscriptionsUiState, onAction: (SubscriptionsAction) -> Unit, fullyHiddenChannelIds: Set<String>) {
    val compact = width < 600f
    val selected = state.selectedChannel
    val entries = remember(visibleItems, state.hiddenSections, state.playlists, state.playlistsLoading, selected?.channelId, state.sectionFilter, fullyHiddenChannelIds) {
        buildList {
            val filter = state.sectionFilter
            fun show(section: SubsSection) = filter == null || filter == section
            if (selected != null) {
                // A fully hidden channel (mod.7) has no rows at all here —
                // not even its section headers with Show buttons — as if
                // it did not exist. It is shown again from the Settings
                // checklist only. (The combined feed below needs no such
                // check: it is built from visibleItems, which already
                // excludes fully hidden channels.)
                if (selected.channelId !in fullyHiddenChannelIds) {
                val channelId = selected.channelId
                val videos = visibleItems.filter { sectionOf(it) == SubsSection.VIDEOS }
                val shorts = visibleItems.filter { sectionOf(it) == SubsSection.SHORTS }
                for ((section, items) in listOf(SubsSection.VIDEOS to videos, SubsSection.SHORTS to shorts).filter { show(it.first) }) {
                    val hidden = "$channelId/${section.key}" in state.hiddenSections
                    add(SubsGridEntry.SectionHeader(channelId, section, items.size, hidden))
                    if (!hidden) items.forEach { add(SubsGridEntry.Video(it)) }
                }
                if (show(SubsSection.PLAYLISTS)) {
                    val playlistsHidden = "$channelId/playlists" in state.hiddenSections
                    add(SubsGridEntry.SectionHeader(channelId, SubsSection.PLAYLISTS, state.playlists.size, playlistsHidden))
                    if (!playlistsHidden) {
                        if (state.playlistsLoading) add(SubsGridEntry.Note(R.string.subs_playlists_loading))
                        else if (state.playlistsFailed) add(SubsGridEntry.Note(R.string.subs_playlists_load_failed))
                        else if (state.playlists.isEmpty()) add(SubsGridEntry.Note(R.string.subs_playlists_empty))
                        else state.playlists.forEach { add(SubsGridEntry.Playlist(it)) }
                    }
                }
                }
            } else {
                // Combined feed, grouped per channel in first-seen order.
                val byChannel = linkedMapOf<String, MutableList<FeedItem.Video>>()
                visibleItems.forEach { byChannel.getOrPut(it.channelId) { mutableListOf() }.add(it) }
                for ((channelId, items) in byChannel) {
                    val name = items.firstOrNull()?.author.orEmpty()
                    add(SubsGridEntry.ChannelHeader(channelId, name))
                    val videos = items.filter { sectionOf(it) == SubsSection.VIDEOS }
                    val shorts = items.filter { sectionOf(it) == SubsSection.SHORTS }
                    for ((section, rows) in listOf(SubsSection.VIDEOS to videos, SubsSection.SHORTS to shorts).filter { show(it.first) }) {
                        val hidden = "$channelId/${section.key}" in state.hiddenSections
                        add(SubsGridEntry.SectionHeader(channelId, section, rows.size, hidden))
                        if (!hidden) rows.forEach { add(SubsGridEntry.Video(it)) }
                    }
                    if (show(SubsSection.PLAYLISTS)) {
                        val playlistsHidden = "$channelId/playlists" in state.hiddenSections
                        add(SubsGridEntry.SectionHeader(channelId, SubsSection.PLAYLISTS, 0, playlistsHidden))
                        if (!playlistsHidden) add(SubsGridEntry.Note(R.string.subs_playlists_select_channel))
                    }
                }
            }
        }
    }
    // Crash guard (v4.0.0-mod.3): grid item keys must be unique. The base key
    // for a Note used entries.indexOf(entry), which returns the FIRST index
    // for equal data-class entries, so two channels each adding the same
    // "Select this channel to see its playlists." note produced duplicate
    // keys and Compose threw "Key was already used". The same applies to a
    // video id appearing twice. Suffix repeats with #2, #3, ... so every
    // entry gets a unique key, without changing what is shown.
    val entryKeys = remember(entries) {
        val seen = mutableMapOf<String, Int>()
        entries.map { entry ->
            val base = when (entry) {
                is SubsGridEntry.Video -> "video-${entry.item.id}"
                is SubsGridEntry.Playlist -> "playlist-${entry.playlist.id}"
                is SubsGridEntry.ChannelHeader -> "channel-${entry.channelId}"
                is SubsGridEntry.SectionHeader -> "section-${entry.channelId}-${entry.section.key}"
                is SubsGridEntry.Note -> "note-${entry.resId}"
            }
            val n = (seen[base] ?: 0) + 1
            seen[base] = n
            if (n == 1) base else "$base#$n"
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(if (compact) 1 else SubscriptionsLayout.columns(width)), state = gridState,
        modifier = Modifier.fillMaxSize().testTag("subscriptions-feed-sections"),
        contentPadding = PaddingValues(start = SubscriptionsLayout.outerPadding(width).dp, end = SubscriptionsLayout.outerPadding(width).dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.GridGap),
    ) {
        items(count = entries.size, key = { entryKeys[it] }, span = { index ->
            when (entries[index]) {
                is SubsGridEntry.Video -> GridItemSpan(1)
                else -> GridItemSpan(maxLineSpan)
            }
        }, contentType = { index ->
            when (entries[index]) {
                is SubsGridEntry.Video -> "video"
                is SubsGridEntry.Playlist -> "playlist"
                else -> "header"
            }
        }) { index ->
            val entry = entries[index]
            when (entry) {
                is SubsGridEntry.ChannelHeader -> {
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppText(entry.name, size = 18, line = 24, weight = FontWeight.Bold, maxLines = 1)
                    }
                }
                is SubsGridEntry.SectionHeader -> {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppText("${stringResource(entry.section.labelRes)} (${entry.count})", Modifier.weight(1f), size = 16, line = 22, weight = FontWeight.Bold)
                        // Download all unwatched (mod.3): one batch download
                        // of this channel's unwatched videos (videos and
                        // shorts) from the loaded feed, through the
                        // download sheet. Only on the Videos header.
                        if (entry.section == SubsSection.VIDEOS) {
                            AppText(stringResource(R.string.subs_download_all),
                                Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                                    onAction(SubscriptionsAction.DownloadAllUnwatched(entry.channelId))
                                }.padding(horizontal = 12.dp, vertical = 6.dp),
                                size = 14, line = 20, color = DesignTokens.Link)
                            // Play all unwatched (mod.18): queue this
                            // channel's unwatched videos and play the
                            // first, one after another. Same header.
                            if (state.playAllEnabled) {
                                AppText(stringResource(R.string.subs_play_all),
                                    Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                                        onAction(SubscriptionsAction.PlayAllUnwatched(entry.channelId))
                                    }.padding(horizontal = 12.dp, vertical = 6.dp),
                                    size = 14, line = 20, color = DesignTokens.Link)
                            }
                        }
                        AppText(stringResource(if (entry.hidden) R.string.subs_show else R.string.subs_hide),
                            Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                                onAction(SubscriptionsAction.ToggleSection(entry.channelId, entry.section.key))
                            }.padding(horizontal = 12.dp, vertical = 6.dp),
                            size = 14, line = 20, color = DesignTokens.Link)
                    }
                }
                is SubsGridEntry.Video -> {
                    // No animateItem here (mod.9): the grid groups videos
                    // per channel, so an appended page inserts items in
                    // the middle of the list — every item below the
                    // insertion would animate its move on every page,
                    // which froze scrolling while Load all was running.
                    Box(Modifier.padding(top = if (compact) 8.dp else 12.dp, bottom = 12.dp)) {
                        SubscriptionsVideoCard(entry.item, compact = compact, watched = entry.item.id in state.watchedIds, watchedEnabled = state.watchedEnabled, onAction = onAction, showProgress = state.progressEnabled,
                            selectionMode = state.selectionMode, selected = entry.item.id in state.selectedVideoIds)
                    }
                }
                is SubsGridEntry.Playlist -> {
                    com.hhst.youtubelite.playlist.presentation.ChannelPlaylistRow(entry.playlist,
                        { onAction(SubscriptionsAction.OpenPlaylist(entry.playlist.id)) },
                        { onAction(SubscriptionsAction.OpenPlaylist(entry.playlist.id)) })
                }
                is SubsGridEntry.Note -> {
                    AppText(stringResource(entry.resId), Modifier.fillMaxWidth().padding(vertical = 8.dp), size = 14, line = 20, color = DesignTokens.Secondary)
                }
            }
        }
        // A fully hidden selected channel shows the empty state too: its
        // rows are all gone (mod.7), so the grid would otherwise be blank
        // except for the footer. The top bar's Back button returns to the
        // combined feed, where the channel does not appear at all.
        val selectedFullyHidden = selected?.channelId?.let { it in fullyHiddenChannelIds } == true
        if ((visibleItems.isEmpty() && state.playlists.isEmpty()) || selectedFullyHidden) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "empty") { SubscriptionsEmpty(content, onAction) }
        }
        item(span = { GridItemSpan(maxLineSpan) }, key = "append") { AppendFooter(content, onAction, state.loadAllActive) }
    }
}

@Composable
private fun SubscriptionsEmpty(content: SubscriptionsContent.Feed, onAction: (SubscriptionsAction) -> Unit) {
    when {
        content.page.nextKey == null ->
            Box(Modifier.fillMaxWidth().padding(top = 96.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AppText(stringResource(R.string.ui_no_videos), size = 20, line = 28, weight = FontWeight.Bold)
                    AppText(stringResource(R.string.ui_new_videos_from_your_subscriptions_will_show_up_here),
                        Modifier.padding(top = 8.dp), color = DesignTokens.Secondary)
                }
            }
        content.append == AppendState.Idle && content.emptyAutoLoads >= 3 -> Box(
            Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center,
        ) {
            AppText(stringResource(R.string.load_more),
                Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable { onAction(SubscriptionsAction.LoadNext) }.padding(12.dp)
                    .testTag("subscriptions-load-more"),
                color = DesignTokens.Secondary)
        }
        else -> Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
            AppText(stringResource(R.string.ui_looking_for_matching_videos), color = DesignTokens.Secondary)
        }
    }
}

@Composable
private fun RetryAppend(retry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        AppText(stringResource(R.string.ui_something_went_wrong_tap_to_retry), Modifier.weight(1f), color = DesignTokens.Secondary)
        PillButton(stringResource(R.string.retry), retry)
    }
}

@Composable
internal fun SubscriptionsArtwork(asset: String, modifier: Modifier = Modifier) {
    com.hhst.youtubelite.ui.design.Artwork(asset, modifier)
}

/**
 * mod.65 suggestion 42: the last swipe action, for the immediate
 * undo bar at the bottom of the Subscriptions screen. Screen-level
 * (not per-card) because Hide removes the card itself at once.
 */
internal object SwipeUndoState {
    // videoId, action ordinal, playlist slot ordinal (mod.71)
    var pending by mutableStateOf<Triple<String, Int, Int>?>(null)
    var stamp by mutableStateOf(0L)
}

@Composable
internal fun SubscriptionsVideoCard(item: FeedItem.Video, compact: Boolean, onAction: (SubscriptionsAction) -> Unit, watched: Boolean = false, watchedEnabled: Boolean = true, showProgress: Boolean = true,
    selectionMode: Boolean = false, selected: Boolean = false) {
    // mod.65 suggestion 42: swipe actions, off by default. While off
    // (or in multi-select) the card is exactly as before.
    val manager = remember {
        org.koin.core.context.GlobalContext.getOrNull()
            ?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>()
    }
    val swipeEnabled = !selectionMode && manager != null &&
        manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.CARD_SWIPE_ENABLED)
    if (!swipeEnabled) {
        SubscriptionsVideoCardBody(item, compact, onAction, watched,
            watchedEnabled, showProgress, selectionMode, selected)
        return
    }
    val rightAction = com.hhst.youtubelite.extension.SwipeCardAction.of(
        manager.cardSwipeRight())
    val leftAction = com.hhst.youtubelite.extension.SwipeCardAction.of(
        manager.cardSwipeLeft())
    if (rightAction == com.hhst.youtubelite.extension.SwipeCardAction.NONE &&
        leftAction == com.hhst.youtubelite.extension.SwipeCardAction.NONE) {
        SubscriptionsVideoCardBody(item, compact, onAction, watched,
            watchedEnabled, showProgress, selectionMode, selected)
        return
    }
    SwipeCardBox(item.id, rightAction, leftAction, onAction) {
        SubscriptionsVideoCardBody(item, compact, onAction, watched,
            watchedEnabled, showProgress, selectionMode, selected)
    }
}

/**
 * The swipe wrapper: dragging the card sideways reveals the chosen
 * action's name behind it before release; releasing past the
 * threshold fires it and raises the undo bar, anything shorter
 * springs back and does nothing.
 */
@Composable
private fun SwipeCardBox(
    videoId: String,
    rightAction: com.hhst.youtubelite.extension.SwipeCardAction,
    leftAction: com.hhst.youtubelite.extension.SwipeCardAction,
    onAction: (SubscriptionsAction) -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    var offsetPx by remember(videoId) { mutableFloatStateOf(0f) }
    val dragDp = with(density) { offsetPx.toDp().value }
    val preview = com.hhst.youtubelite.extension.SwipeCardLogic
        .previewAction(dragDp, rightAction, leftAction)
    // mod.71: a playlist swipe names its playlist while dragging
    // («التحميل لاحقًا» by default on the left).
    val swipeManager = remember {
        org.koin.core.context.GlobalContext.getOrNull()
            ?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>()
    }
    val previewLabel = preview?.let { action ->
        if (action == com.hhst.youtubelite.extension.SwipeCardAction.PLAYLIST &&
            swipeManager != null) {
            val slot = if (dragDp > 0) {
                com.hhst.youtubelite.extension.SwipePlaylistSlot.SUBS_RIGHT
            } else {
                com.hhst.youtubelite.extension.SwipePlaylistSlot.SUBS_LEFT
            }
            swipeManager.swipePlaylistTarget(slot)
                .displayTitle(swipeManager.downloadLaterTitle())
        } else {
            stringResource(swipeActionLabelRes(action))
        }
    }
    Box(Modifier.fillMaxWidth().clipToBounds()) {
        if (preview != null && previewLabel != null) {
            Box(
                Modifier.matchParentSize()
                    .background(DesignTokens.Link.copy(alpha = 0.16f))
                    .padding(horizontal = 16.dp),
                contentAlignment = if (dragDp > 0) Alignment.CenterStart
                    else Alignment.CenterEnd,
            ) {
                AppText(previewLabel, size = 15, line = 20,
                    weight = FontWeight.Bold, color = DesignTokens.Link)
            }
        }
        Box(
            Modifier.offset {
                androidx.compose.ui.unit.IntOffset(
                    offsetPx.toInt().coerceIn(-600, 600), 0)
            }
                .pointerInput(videoId, rightAction, leftAction) {
                    detectHorizontalDragGestures(
                            onDragEnd = {
                                val fired = com.hhst.youtubelite.extension
                                    .SwipeCardLogic.actionForDrag(
                                        with(density) { offsetPx.toDp().value },
                                        rightAction, leftAction)
                                val slot = if (offsetPx > 0) {
                                    com.hhst.youtubelite.extension
                                        .SwipePlaylistSlot.SUBS_RIGHT
                                } else {
                                    com.hhst.youtubelite.extension
                                        .SwipePlaylistSlot.SUBS_LEFT
                                }
                                offsetPx = 0f
                                if (fired != null) {
                                    onAction(SubscriptionsAction.SwipeCard(
                                        videoId, fired.ordinal, slot.ordinal))
                                    if (fired != com.hhst.youtubelite.extension
                                            .SwipeCardAction.DOWNLOAD) {
                                        SwipeUndoState.pending =
                                            Triple(videoId, fired.ordinal, slot.ordinal)
                                        SwipeUndoState.stamp =
                                            System.currentTimeMillis()
                                    }
                                }
                            },
                            onDragCancel = { offsetPx = 0f },
                        ) { change, dragAmount ->
                            offsetPx += dragAmount
                            change.consume()
                        }
                },
        ) { content() }
    }
}

internal fun swipeActionLabelRes(
    action: com.hhst.youtubelite.extension.SwipeCardAction,
): Int = when (action) {
    com.hhst.youtubelite.extension.SwipeCardAction.NONE ->
        R.string.settings_swipe_none
    com.hhst.youtubelite.extension.SwipeCardAction.HIDE ->
        R.string.settings_swipe_hide
    com.hhst.youtubelite.extension.SwipeCardAction.WATCHED ->
        R.string.settings_swipe_watched
    com.hhst.youtubelite.extension.SwipeCardAction.WATCH_LATER ->
        R.string.settings_swipe_watch_later
    com.hhst.youtubelite.extension.SwipeCardAction.DOWNLOAD ->
        R.string.settings_swipe_download
    com.hhst.youtubelite.extension.SwipeCardAction.PLAYLIST ->
        R.string.settings_swipe_playlist
}

@Composable
private fun SubscriptionsVideoCardBody(item: FeedItem.Video, compact: Boolean, onAction: (SubscriptionsAction) -> Unit, watched: Boolean = false, watchedEnabled: Boolean = true, showProgress: Boolean = true,
    // Multi-select (mod.18 item 1b): in selection mode a tap selects
    // the video instead of opening it (long-press still opens the
    // Watch Later sheet); a selected card gets a link-coloured border.
    selectionMode: Boolean = false, selected: Boolean = false) {
    Column(Modifier.testTag("subs-item-${item.id}")) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(if (compact) 0.dp else 12.dp))
            .then(if (selected) Modifier.border(2.dp, DesignTokens.Link, RoundedCornerShape(if (compact) 0.dp else 12.dp)) else Modifier)
            .combinedClickable(
                onClick = {
                    if (selectionMode) onAction(SubscriptionsAction.ToggleSelectVideo(item.id))
                    else {
                        com.hhst.youtubelite.watch.domain.WatchProvisionalStore.put(item.toProvisional())
                        onAction(SubscriptionsAction.OpenVideo(item.id))
                    }
                },
                // Long-press (mod.16): the Watch Later / thumbnail /
                // watched sheet, instead of toggling watched directly
                // (that action is the sheet's third row).
                onLongClick = { onAction(SubscriptionsAction.OpenLongPressMenu(item.id)) },
            )
            .appDescription(R.string.a11y_title_duration, item.title, item.duration)) {
            VideoArtwork(item.id, item.artwork, Modifier.fillMaxSize())
            if (watched) {
                Box(Modifier.align(Alignment.TopStart).padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)) {
                    AppText(stringResource(R.string.subs_watched_badge), size = 12, line = 16, weight = FontWeight.Medium, color = Color.White)
                }
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(8.dp)
                .background(if (item.live) DesignTokens.Red else Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp)) {
                AppText(item.duration, size = 12, line = 16, weight = FontWeight.Medium, color = Color.White)
            }
            // Watch-progress bar (mod.16): same red bar as the Home feed.
            if (showProgress) item.progress?.let { progress ->
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.Black.copy(alpha = 0.5f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(DesignTokens.Red))
                }
            }
        }
        if (compact) {
            Row(Modifier.padding(start = 12.dp, top = 8.dp, end = 0.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button) {
                    onAction(SubscriptionsAction.OpenChannel(item.channelId))
                }.testTag("subs-channel-${item.channelId}").appDescription(R.string.a11y_go_to_channel, item.author)) {
                    SubscriptionsArtwork(item.avatar.orEmpty(), Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    Column(Modifier.padding(end = 48.dp)
                        .combinedClickable(
                            onClick = {
                                if (selectionMode) onAction(SubscriptionsAction.ToggleSelectVideo(item.id))
                                else {
                                    com.hhst.youtubelite.watch.domain.WatchProvisionalStore.put(item.toProvisional())
                                    onAction(SubscriptionsAction.OpenVideo(item.id))
                                }
                            },
                            onLongClick = { onAction(SubscriptionsAction.OpenLongPressMenu(item.id)) },
                        )) {
                        AppText(rememberDeArrowTitle(item.id, item.title), size = 14, exactLineHeight = 17.5.sp, weight = FontWeight.Medium, maxLines = 2)
                        AppText(listOf(item.author, item.metadata).filter(String::isNotBlank).joinToString(" · "), Modifier.padding(top = 3.dp),
                            size = 12, line = 14, color = DesignTokens.Secondary, maxLines = 1)
                        if (watched) AppText(stringResource(R.string.subs_watched_badge), Modifier.padding(top = 2.dp), size = 12, line = 14, color = DesignTokens.Secondary)
                    }
                    AppIconButton(AppIcon.More, stringResource(R.string.a11y_more_actions_for, item.title),
                        modifier = Modifier.align(Alignment.TopEnd), diameter = 48.dp) {
                        onAction(SubscriptionsAction.OpenMenu(item.id))
                    }
                }
            }
        } else {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) {
                    onAction(SubscriptionsAction.OpenChannel(item.channelId))
                }.testTag("subs-channel-${item.channelId}").appDescription(R.string.a11y_go_to_channel, item.author)) {
                    SubscriptionsArtwork(item.avatar.orEmpty(), Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    Column(Modifier.combinedClickable(
                        onClick = {
                            if (selectionMode) onAction(SubscriptionsAction.ToggleSelectVideo(item.id))
                            else {
                                com.hhst.youtubelite.watch.domain.WatchProvisionalStore.put(item.toProvisional())
                                onAction(SubscriptionsAction.OpenVideo(item.id))
                            }
                        },
                        onLongClick = { onAction(SubscriptionsAction.OpenLongPressMenu(item.id)) },
                    )) {
                        AppText(rememberDeArrowTitle(item.id, item.title), Modifier.padding(end = 24.dp), size = 16, line = 22, weight = FontWeight.Medium, maxLines = 2)
                        AppText(listOf(item.author, item.metadata).filter(String::isNotBlank).joinToString(" · "), Modifier.padding(top = 2.dp), size = 12, line = 18,
                            color = DesignTokens.Secondary, maxLines = 1)
                    }
                    AppIconButton(AppIcon.More, stringResource(R.string.a11y_more_actions_for, item.title),
                        modifier = Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp),
                        diameter = 40.dp) { onAction(SubscriptionsAction.OpenMenu(item.id)) }
                }
            }
        }
    }
}

@Composable
internal fun SubscriptionsError(onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("subscriptions-error").padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        AppText(stringResource(R.string.ui_something_went_wrong), size = 20, line = 28, weight = FontWeight.Bold)
        AppText(stringResource(R.string.ui_please_try_again), Modifier.padding(top = 8.dp, bottom = 20.dp), color = DesignTokens.Secondary)
        PillButton(stringResource(R.string.retry), onRetry)
    }
}

/**
 * Long-press sheet (mod.16): one long-press on a video offers three
 * actions — save it to Watch Later (the stock save, same as the
 * three-dot menu), show its thumbnail enlarged, and mark it watched
 * (the old long-press action, kept as the sheet's third row). The sheet
 * closes on any choice (onDismiss runs before the action).
 */
@Composable
private fun LongPressVideoSheet(video: FeedItem.Video, watched: Boolean, watchedEnabled: Boolean,
    onAction: (SubscriptionsAction) -> Unit, onDismiss: () -> Unit, blockerEnabled: Boolean = true) {
    // Mod.15 lesson: resolve every string as a plain statement in the
    // composable body first — never inside a lambda.
    val hideVideoLabel = stringResource(R.string.subs_hide_video)
    val blockChannelLabel = stringResource(R.string.subs_block_channel)
    val items = buildList {
        add(MenuSheetItem(AppIcon.Clock, stringResource(R.string.ui_save_to_watch_later)))
        add(MenuSheetItem(AppIcon.OpenWith, stringResource(R.string.subs_view_thumbnail)))
        if (watchedEnabled) add(MenuSheetItem(AppIcon.Check,
            stringResource(if (watched) R.string.subs_mark_unwatched else R.string.subs_mark_watched)))
        // Hide video (mod.20 item 3): hides this video from the feed
        // WITHOUT marking it read — it can be restored from the Hidden
        // videos list.
        add(MenuSheetItem(AppIcon.Close, hideVideoLabel))
        // Block channel (mod.20 item 9): one tap blocks this video's
        // channel — its videos vanish from the feed. Hidden while the
        // blocker toggle is off (nothing is blocked then).
        if (blockerEnabled) add(MenuSheetItem(AppIcon.Block, blockChannelLabel))
    }
    // Actions in the same order as the rows above, so the index the
    // sheet reports always runs the row that was tapped — even when
    // the watched row is absent (toggle off) and the indices shift.
    val actions = buildList<() -> Unit> {
        add { onAction(SubscriptionsAction.SaveWatchLater(video.id)) }
        add { onAction(SubscriptionsAction.ViewThumbnail(video.id)) }
        if (watchedEnabled) add { onAction(SubscriptionsAction.ToggleWatched(video.id)) }
        add { onAction(SubscriptionsAction.HideVideo(video.id)) }
        if (blockerEnabled) add { onAction(SubscriptionsAction.BlockChannel(video.channelId)) }
    }
    MenuBottomSheet(
        items = items,
        onDismiss = onDismiss,
        onSelect = { index ->
            onDismiss()
            actions.getOrNull(index)?.invoke()
        },
        paneTitle = video.title,
    )
}

/**
 * Big thumbnail (mod.16): the video's artwork enlarged, with its title
 * and channel — tap anywhere (or Back) to close.
 */
@Composable
private fun ThumbnailDialog(video: FeedItem.Video, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.Black)
            .clickable(role = Role.Button) { onDismiss() }.padding(16.dp)) {
            VideoArtwork(video.id, video.artwork, Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(8.dp)))
            AppText(video.title, Modifier.padding(top = 12.dp), size = 16, line = 22, weight = FontWeight.Medium, color = Color.White, maxLines = 2)
            AppText(video.author, Modifier.padding(top = 4.dp), size = 12, line = 16, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
        }
    }
}

@Composable
private fun ChannelsOverlay(channels: SubscriptionsChannels, hiddenSections: Set<String>,
    autoDownloadChannels: Set<String>, autoDownloadEnabled: Boolean, groupOf: Map<String, String>,
    listState: LazyListState, onAction: (SubscriptionsAction) -> Unit, modifier: Modifier = Modifier,
    // Mod.18: pin / snooze / new-video notification controls, all
    // per-channel from this directory (the feed hides snoozed channels,
    // so the overlay is where a snooze is ended again).
    pinnedChannels: Set<String> = emptySet(), snoozedChannels: Map<String, Long> = emptyMap(),
    notifyChannels: Set<String> = emptySet(), notifyEnabled: Boolean = false,
    pinEnabled: Boolean = true, snoozeEnabled: Boolean = true,
    // Mod.20 item 9: video blocker — block / unblock a channel from
    // its row. A blocked channel stays listed here (it has no strip
    // row and no feed rows), so this is where it is unblocked again.
    blockedChannels: Map<String, String> = emptyMap(), blockerEnabled: Boolean = true) {
    // Snooze dialog (mod.18): which channel the 7/30-day picker is open for.
    var snoozeChannel by remember { mutableStateOf<SubscribedChannel?>(null) }
    Box(modifier.fillMaxSize().background(DesignTokens.Background).testTag("channels-overlay")) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = DesignTokens.TopBarHeight), verticalAlignment = Alignment.CenterVertically) {
                AppIconButton(AppIcon.Back, stringResource(R.string.a11y_back), diameter = 48.dp) { onAction(SubscriptionsAction.CloseChannels) }
                AppText(stringResource(R.string.all_subscriptions), Modifier.weight(1f).padding(end = 16.dp), size = 20, line = 28, weight = FontWeight.Bold, maxLines = 1)
            }
            when (channels) {
                SubscriptionsChannels.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    LoadingSpinner()
                }
                SubscriptionsChannels.Failed -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    AppText(stringResource(R.string.ui_couldn_t_load_channels), size = 20, line = 28, weight = FontWeight.Bold)
                    AppText(stringResource(R.string.ui_your_subscriptions_feed_is_still_available), Modifier.padding(top = 8.dp, bottom = 20.dp),
                        color = DesignTokens.Secondary)
                    PillButton(stringResource(R.string.retry), retryable@{ onAction(SubscriptionsAction.RetryChannels) })
                }
                is SubscriptionsChannels.Ready -> {
                    // Channels with any hidden section, so each can be shown
                    // again from here even when it has no items in the feed
                    // (a hidden section's header only exists in the feed
                    // while the channel has items on the current page).
                    val hiddenChannels = channels.channels.filter { channel ->
                        listOf("videos", "shorts", "playlists").any { "${channel.channelId}/$it" in hiddenSections }
                    }
                    LazyColumn(Modifier.fillMaxSize().testTag("channels-list"), state = listState,
                    contentPadding = PaddingValues(top = 13.dp, bottom = 24.dp)) {
                    // Watch Later (mod.16): the saved-for-later list, at
                    // the top of the channel directory — long-press a video
                    // in the feed to add to it.
                    item(key = "watch-later") {
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) { onAction(SubscriptionsAction.OpenWatchLater) }
                            .testTag("channels-watch-later"),
                            verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(AppIcon.Clock, Modifier.size(24.dp), color = DesignTokens.Link)
                            AppText(stringResource(R.string.ui_watch_later), Modifier.padding(start = 16.dp),
                                size = 16, line = 24, weight = FontWeight.Medium)
                        }
                    }
                    if (channels.channels.isEmpty()) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(top = 96.dp), contentAlignment = Alignment.Center) {
                                AppText(stringResource(R.string.ui_no_channels_yet), color = DesignTokens.Secondary)
                            }
                        }
                    }
                    listItems(channels.channels, key = { it.channelId }) { channel ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 16.dp, vertical = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) { onAction(SubscriptionsAction.SelectChannel(channel.channelId)) }
                            .testTag("channels-row-${channel.channelId}"),
                            verticalAlignment = Alignment.CenterVertically) {
                            SubscriptionAvatar(channel, 48.dp, "channels-new-${channel.channelId}")
                            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                                AppText(channel.name, size = 16, line = 24, maxLines = 1)
                                // Channel groups (mod.17): the group this
                                // channel belongs to, when it has one.
                                // Assignment happens in Settings (the
                                // channels checklist), not here.
                                groupOf[channel.channelId]?.let { group ->
                                    AppText(group, size = 14, line = 20, maxLines = 1, color = DesignTokens.Secondary)
                                }
                                // Snoozed (mod.18): until when this channel
                                // is hidden; it returns by itself then.
                                snoozedChannels[channel.channelId]?.let { until ->
                                    AppText(stringResource(R.string.subs_snooze_until, formatSnoozeUntil(until)),
                                        size = 14, line = 20, maxLines = 1, color = DesignTokens.Secondary)
                                }
                                if (channel.metadata.isNotBlank()) AppText(channel.metadata, size = 14, line = 20, maxLines = 1, color = DesignTokens.Secondary)
                            }
                            // Auto-download (mod.16): per-channel opt-in,
                            // shown only while the master toggle is on.
                            // Blue download icon = this channel's new
                            // videos download by themselves.
                            if (autoDownloadEnabled) {
                                val auto = channel.channelId in autoDownloadChannels
                                AppIconButton(AppIcon.Download,
                                    stringResource(R.string.subs_auto_download_toggle, channel.name),
                                    modifier = Modifier.testTag("channels-autodownload-${channel.channelId}"),
                                    color = if (auto) DesignTokens.Link else DesignTokens.Secondary) {
                                    onAction(SubscriptionsAction.ToggleAutoDownload(channel.channelId))
                                }
                            }
                            // New-video notifications (mod.18): per-channel
                            // opt-in, shown only while the master toggle is
                            // on. Blue bell = this channel's uploads notify.
                            if (notifyEnabled) {
                                val notify = channel.channelId in notifyChannels
                                AppIconButton(AppIcon.Bell,
                                    stringResource(R.string.subs_notify_toggle, channel.name),
                                    modifier = Modifier.testTag("channels-notify-${channel.channelId}"),
                                    color = if (notify) DesignTokens.Link else DesignTokens.Secondary) {
                                    onAction(SubscriptionsAction.ToggleNotifyChannel(channel.channelId))
                                }
                            }
                            // Snooze (mod.18): hide this channel for 7 or
                            // 30 days from a picker; a snoozed channel's
                            // clock opens the same picker to end it early.
                            if (snoozeEnabled) {
                                val snoozed = channel.channelId in snoozedChannels
                                AppIconButton(AppIcon.Clock,
                                    stringResource(R.string.subs_snooze_title),
                                    modifier = Modifier.testTag("channels-snooze-${channel.channelId}"),
                                    color = if (snoozed) DesignTokens.Link else DesignTokens.Secondary) {
                                    snoozeChannel = channel
                                }
                            }
                            // Pin (mod.18): pinned channels stay first in
                            // the avatar strip. Text, not an icon — there
                            // is no pin icon in AppIcon.
                            if (pinEnabled) {
                                val pinned = channel.channelId in pinnedChannels
                                AppText(stringResource(if (pinned) R.string.subs_unpin else R.string.subs_pin),
                                    Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                                        onAction(SubscriptionsAction.TogglePinChannel(channel.channelId))
                                    }.padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("channels-pin-${channel.channelId}"),
                                    size = 13, line = 18, color = DesignTokens.Link)
                            }
                            // Video blocker (mod.20 item 9): block this
                            // channel with one tap — its videos vanish
                            // from the feed (and search). A blocked
                            // channel reads Unblock here, so it can be
                            // undone from the same row. Text, not an
                            // icon — like Pin above.
                            if (blockerEnabled) {
                                val blocked = channel.channelId in blockedChannels
                                AppText(stringResource(if (blocked) R.string.subs_unblock else R.string.subs_block),
                                    Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                                        onAction(if (blocked) SubscriptionsAction.UnblockChannel(channel.channelId)
                                        else SubscriptionsAction.BlockChannel(channel.channelId))
                                    }.padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("channels-block-${channel.channelId}"),
                                    size = 13, line = 18, color = DesignTokens.Link)
                            }
                        }
                    }
                    if (channels.nextKey != null) {
                        item(key = "channels-append") {
                            DirectoryAppendFooter(channels.append) { onAction(SubscriptionsAction.LoadMoreChannels) }
                        }
                    }
                    if (hiddenChannels.isNotEmpty()) {
                        item(key = "hidden-channels-header") {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                AppText(stringResource(R.string.subs_hidden_channels), size = 16, line = 22, weight = FontWeight.Bold)
                            }
                        }
                        listItems(hiddenChannels, key = { "hidden-${it.channelId}" }) { channel ->
                            // Mod (mod.15 fix): stringResource cannot be
                            // called inside joinToString's transform lambda
                            // (not a @Composable context) — resolve the
                            // labels first, then join the plain strings.
                            val videosLabel = stringResource(SubsSection.VIDEOS.labelRes)
                            val shortsLabel = stringResource(SubsSection.SHORTS.labelRes)
                            val playlistsLabel = stringResource(SubsSection.PLAYLISTS.labelRes)
                            val hiddenLabels = listOf(
                                SubsSection.VIDEOS to videosLabel,
                                SubsSection.SHORTS to shortsLabel,
                                SubsSection.PLAYLISTS to playlistsLabel,
                            )
                                .filter { "${channel.channelId}/${it.first.key}" in hiddenSections }
                                .joinToString(", ") { it.second }
                            Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 16.dp, vertical = 8.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { onAction(SubscriptionsAction.SelectChannel(channel.channelId)) }
                                .testTag("channels-hidden-row-${channel.channelId}"),
                                verticalAlignment = Alignment.CenterVertically) {
                                SubscriptionAvatar(channel, 48.dp, "channels-hidden-new-${channel.channelId}")
                                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                                    AppText(channel.name, size = 16, line = 24, maxLines = 1)
                                    AppText(stringResource(R.string.subs_hidden_sections, hiddenLabels), size = 14, line = 20, maxLines = 1, color = DesignTokens.Secondary)
                                }
                                AppText(stringResource(R.string.subs_show), Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                                    onAction(SubscriptionsAction.ShowChannel(channel.channelId))
                                }.padding(horizontal = 12.dp, vertical = 6.dp),
                                    size = 14, line = 20, color = DesignTokens.Link)
                            }
                        }
                    }
                    }
                }
            }
        }
        // Snooze picker (mod.18): 7 or 30 days, or end the snooze early
        // when this channel is already snoozed.
        snoozeChannel?.let { channel ->
            val snoozed = channel.channelId in snoozedChannels
            AppAlertDialog(
                onDismissRequest = { snoozeChannel = null },
                title = { AppText(stringResource(R.string.subs_snooze_title), size = 16, line = 22, weight = FontWeight.Medium) },
                text = {
                    Column {
                        AppText(channel.name, size = 14, line = 20, color = DesignTokens.Secondary)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .clickable(role = Role.Button) {
                                onAction(SubscriptionsAction.SnoozeChannel(channel.channelId, 7))
                                snoozeChannel = null
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            AppText(stringResource(R.string.subs_snooze_7), Modifier.weight(1f), size = 14, line = 20)
                        }
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .clickable(role = Role.Button) {
                                onAction(SubscriptionsAction.SnoozeChannel(channel.channelId, 30))
                                snoozeChannel = null
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            AppText(stringResource(R.string.subs_snooze_30), Modifier.weight(1f), size = 14, line = 20)
                        }
                        if (snoozed) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
                                .clickable(role = Role.Button) {
                                    onAction(SubscriptionsAction.UnsnoozeChannel(channel.channelId))
                                    snoozeChannel = null
                                }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                AppText(stringResource(R.string.subs_snooze_end), Modifier.weight(1f), size = 14, line = 20,
                                    color = DesignTokens.Link)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    AppTextButton(onClick = { snoozeChannel = null }) {
                        AppText(stringResource(R.string.cancel))
                    }
                })
        }
    }
}

@Composable
private fun DirectoryAppendFooter(append: com.hhst.youtubelite.home.domain.AppendState, onLoadMore: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
        when (append) {
            com.hhst.youtubelite.home.domain.AppendState.Loading -> LoadingSpinner()
            com.hhst.youtubelite.home.domain.AppendState.Failed -> PillButton(stringResource(R.string.retry)) { onLoadMore() }
            com.hhst.youtubelite.home.domain.AppendState.Idle -> PillButton(stringResource(R.string.load_more)) { onLoadMore() }
        }
    }
}
