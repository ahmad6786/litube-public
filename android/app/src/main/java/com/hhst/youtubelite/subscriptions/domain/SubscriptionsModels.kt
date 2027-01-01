package com.hhst.youtubelite.subscriptions.domain

import com.hhst.youtubelite.home.domain.FeedItem
import com.hhst.youtubelite.subscriptions.additions.SubsSection

data class SubscriptionsPage(
    val items: List<FeedItem.Video>,
    val channels: List<SubscribedChannel>,
    val nextKey: String? = null,
)

data class SubscribedChannel(
    val channelId: String,
    val name: String,
    val avatar: String,
    val metadata: String,
    val hasNewContent: Boolean = false,
    /** The server's FEsubscriptions channel filter, independent of channel-home navigation. */
    val subscriptionParams: String? = null,
)

data class ChannelDirectoryPage(val channels: List<SubscribedChannel>, val nextKey: String? = null)

sealed interface SubscriptionsContent {
    data object Loading : SubscriptionsContent
    data class SignedOut(val prompt: com.hhst.youtubelite.library.domain.SignInPrompt) : SubscriptionsContent
    /**
     * A filtered page can be empty while the server still has more; [emptyAutoLoads]
     * bounds the automatic continuations — past the bound the screen offers Load more.
     */
    data class Feed(
        val page: SubscriptionsPage,
        val append: com.hhst.youtubelite.home.domain.AppendState = com.hhst.youtubelite.home.domain.AppendState.Idle,
        val emptyAutoLoads: Int = 0,
    ) : SubscriptionsContent
    data object Failed : SubscriptionsContent
}

/** The subscribed-channel list is its own read: it loads and fails independently of the feed. */
sealed interface SubscriptionsChannels {
    data object Loading : SubscriptionsChannels
    data class Ready(
        val channels: List<SubscribedChannel>,
        /** Continuation for the directory; null when every subscribed channel is present. */
        val nextKey: String? = null,
        val append: com.hhst.youtubelite.home.domain.AppendState = com.hhst.youtubelite.home.domain.AppendState.Idle,
    ) : SubscriptionsChannels
    data object Failed : SubscriptionsChannels
}

sealed interface SubscriptionsOverlay {
    data object None : SubscriptionsOverlay
    data object Search : SubscriptionsOverlay
    data object Channels : SubscriptionsOverlay
    data class Menu(val videoId: String) : SubscriptionsOverlay
}

data class SubscriptionsUiState(
    val signedIn: Boolean = false,
    val content: SubscriptionsContent = SubscriptionsContent.Loading,
    /** Subscribed channels for the overlay and the phone avatar strip; separate from the feed read. */
    val channels: SubscriptionsChannels = SubscriptionsChannels.Loading,
    val overlay: SubscriptionsOverlay = SubscriptionsOverlay.None,
    val query: String = "",
    val selectedChip: SubscriptionsChip = SubscriptionsChip.All,
    val selectedChannel: SubscribedChannel? = null,
    /** Chips the backend can serve; production hides the lanes the server rejects. */
    val chips: List<SubscriptionsChip> = SubscriptionsChip.entries,
    /** Production mode: the item menu writes through the save sheet and feedback rows hide. */
    val live: Boolean = false,
    /** Set while the open menu's deferred get_panel read is in flight. */
    val menuLoading: Boolean = false,
    /** Set when that read failed; the sheet offers one retry row. */
    val menuFailed: Boolean = false,
    /** Set when a read came back as a `/sorry` traffic challenge; loaded rows stay visible. */
    val verification: com.hhst.youtubelite.core.VerificationRequired? = null,
    // --- Subscriptions additions (all additive; defaults keep stock behaviour) ---
    /** Video ids marked watched: manual long-press OR a completed download. Survives file deletion. */
    val watchedIds: Set<String> = emptySet(),
    /** Playlists of the selected channel, loaded on demand (empty in the combined feed). */
    val playlists: List<com.hhst.youtubelite.playlist.domain.PlaylistSummary> = emptyList(),
    val playlistsLoading: Boolean = false,
    val playlistsFailed: Boolean = false,
    /** Effective last-N-days window for the current view; 0 = no window. */
    val windowDays: Int = 7,
    val sectionsEnabled: Boolean = true,
    val windowEnabled: Boolean = true,
    val watchedEnabled: Boolean = true,
    val refreshOnOpenEnabled: Boolean = true,
    /** Hidden sections, as "channelId/videos|shorts|playlists". */
    val hiddenSections: Set<String> = emptySet(),
    /** Header behaviour: false = Pinned (default), true = Collapsing. */
    val headerCollapsing: Boolean = false,
    /** Top section filter: null = show all sections. Session-only, resets to All. */
    val sectionFilter: SubsSection? = null,
    /** Hide watched videos from the feed (toggle, default off). */
    val hideWatchedEnabled: Boolean = false,
    /** Show the "Load all" button at the top of the feed (toggle, default on). */
    val loadAllEnabled: Boolean = true,
    /** Auto-load window (mod.30): fill the whole selected period on open and on
     *  refresh, instead of waiting for "Load more". Toggle, default off. */
    val autoLoadWindowEnabled: Boolean = false,
    /** A Load-all chain is running: pages are being fetched one after another. */
    val loadAllActive: Boolean = false,
    /** Pill-row design: 0 = Pills (default), 1 = Segmented, 2 = Compact. */
    val pillDesign: Int = 0,
    /** Feed layout: 0 = Current grid (default), 1 = List, 2 = Large cards. */
    val feedLayout: Int = 0,
    /** In-feed search text: matches video title or channel name. Session-only. */
    val searchQuery: String = "",
    // --- Mod.16 additions ---
    /** Custom channel order for the avatar strip: channel ids in strip
     *  order. Empty = the server order. */
    val channelOrder: List<String> = emptyList(),
    /** Drag the channel avatars in the strip to reorder them (toggle, default on). */
    val reorderEnabled: Boolean = true,
    /** Chronological feed (mod.27): merge every channel's videos into one
     *  list sorted by publish date (default) instead of grouping the feed
     *  per channel. */
    val chronologicalFeed: Boolean = true,
    /** Auto-download new videos from chosen channels (toggle, default off). */
    val autoDownloadEnabled: Boolean = false,
    /** Auto-download network mode: true = Wi-Fi only (default), false = any network. */
    val autoDownloadWifiOnly: Boolean = true,
    /** Channels whose new videos auto-download. */
    val autoDownloadChannels: Set<String> = emptySet(),
    /** Show the watch-progress bar on video thumbnails (toggle, default on). */
    val progressEnabled: Boolean = true,
    /** Show the unwatched-videos count for the current window (toggle, default on). */
    val unwatchedCountEnabled: Boolean = true,
    /** Long-press sheet (mod.16): the video whose Watch Later / thumbnail /
     *  watched sheet is open, or null. Session-only. */
    val longPressVideoId: String? = null,
    /** Big-thumbnail dialog (mod.16): the video shown enlarged, or null. Session-only. */
    val thumbnailVideoId: String? = null,
    // --- Mod.17 additions ---
    /** Channel groups (toggle, default on). */
    val groupsEnabled: Boolean = true,
    /** User-defined named channel groups. */
    val channelGroups: List<String> = emptyList(),
    /** Channel id -> group name (only channels in a group are listed). */
    val groupOf: Map<String, String> = emptyMap(),
    /** The group the feed is filtered to; null = all groups. Session-only. */
    val selectedGroup: String? = null,
    // --- Mod.18 additions ---
    /** Bulk mark-as-watched (all visible / date range / multi-select); toggle, default on. */
    val markWatchedEnabled: Boolean = true,
    /** Snooze a channel for 7 or 30 days; toggle, default on. */
    val snoozeEnabled: Boolean = true,
    /** Channels currently snoozed (hidden until their stored expiry). */
    val snoozedChannels: Map<String, Long> = emptyMap(),
    /** Pin channels first in the avatar strip; toggle, default on. */
    val pinChannelsEnabled: Boolean = true,
    /** Pinned channel ids (stay first in the strip whatever the manual order says). */
    val pinnedChannels: Set<String> = emptySet(),
    /** Filter the feed by video length; toggle, default on. */
    val durationFilterEnabled: Boolean = true,
    /** Active duration filter; null = all lengths. Session-only. */
    val durationFilter: com.hhst.youtubelite.subscriptions.additions.SubsDurationFilter? = null,
    /** New-video notifications for chosen channels; toggle, default off. */
    val newVideoNotifyEnabled: Boolean = false,
    /** Channels whose new uploads notify. */
    val notifyChannels: Set<String> = emptySet(),
    /** Oldest-first sort option; toggle, default on (default order stays newest-first). */
    val oldestFirstEnabled: Boolean = true,
    /** Show the feed oldest-first; false = newest-first (default). Session-only. */
    val oldestFirst: Boolean = false,
    /** Play all unwatched of a channel, one after another; toggle, default on. */
    val playAllEnabled: Boolean = true,
    /** Per-channel download quality; toggle, default on. */
    val channelQualityEnabled: Boolean = true,
    /** Multi-select mode (mod.18 item 1b): taps select videos instead of opening them. Session-only. */
    val selectionMode: Boolean = false,
    /** Video ids selected in multi-select mode. Session-only. */
    val selectedVideoIds: Set<String> = emptySet(),
    // --- Mod.20 additions ---
    /** Video ids hidden from the feed (long-press -> Hide video); hiding
     *  does NOT mark the video watched, so unhiding restores it as-is. */
    val hiddenVideoIds: Set<String> = emptySet(),
    /** "Continue watching" row (started but unfinished videos); toggle, default on. */
    val continueWatchingEnabled: Boolean = true,
    /** Video blocker; toggle, default on — while off, nothing is blocked. */
    val blockerEnabled: Boolean = true,
    /** Blocked channels, id -> name; their videos vanish from the feed. */
    val blockedChannels: Map<String, String> = emptyMap(),
    /** Auto-block keywords (title or channel name, case-insensitive). */
    val blockerKeywords: List<String> = emptyList(),
    /** Auto-block videos with fewer views than this; 0 = off. */
    val blockerMinViews: Int = 0,
    /** Auto-block by title language: "" = off, "ar" = Arabic-script titles,
     *  "other" = non-Arabic-script titles. */
    val blockerLanguage: String = "",
)

enum class SubscriptionsChip(val label: String) {
    All("All"), Today("Today"), ContinueWatching("Continue watching"),
    Unwatched("Unwatched"), Live("Live"), Posts("Posts");
}

sealed interface SubscriptionsNavigationRequest {
    data class Watch(val videoId: String) : SubscriptionsNavigationRequest
    data class Channel(val channelId: String) : SubscriptionsNavigationRequest
    data class Playlist(val playlistId: String) : SubscriptionsNavigationRequest
    data class Search(val query: String) : SubscriptionsNavigationRequest
    data class MenuAction(val videoId: String, val action: com.hhst.youtubelite.home.domain.FeedMenuAction) : SubscriptionsNavigationRequest
    data class Destination(val tab: com.hhst.youtubelite.ui.components.MainTab) : SubscriptionsNavigationRequest
    data class OpenVerification(val challengeUrl: String) : SubscriptionsNavigationRequest
    data object Manage : SubscriptionsNavigationRequest
    data object SignIn : SubscriptionsNavigationRequest
    data object VoiceSearch : SubscriptionsNavigationRequest
    /** Batch download of one channel's unwatched videos, via the download sheet. */
    data class DownloadAllVideo(val id: String, val title: String, val author: String, val artwork: String,
                                /** mod.40: the channel avatar, so the download keeps it. */
                                val avatar: String? = null)
    data class DownloadAll(val channelId: String, val channelName: String, val videos: List<DownloadAllVideo>) : SubscriptionsNavigationRequest
    /** Batch download of a whole channel group's unwatched videos (mod.20 item 8), via the download sheet. */
    data class DownloadAllGroup(val groupName: String, val videos: List<DownloadAllVideo>) : SubscriptionsNavigationRequest
    /** Open the dedicated Mod additions settings page (mod.4 shortcut). */
    data object OpenModSettings : SubscriptionsNavigationRequest
    /** Open the Watch Later playlist (mod.16). */
    data object WatchLater : SubscriptionsNavigationRequest
}

sealed interface SubscriptionsAction {
    data object Retry : SubscriptionsAction
    data object LoadNext : SubscriptionsAction
    /** Load every remaining page of the current view, one after another (manual tap only). */
    data object LoadAll : SubscriptionsAction
    data object OpenSearch : SubscriptionsAction
    data object CloseOverlay : SubscriptionsAction
    data class QueryChanged(val query: String) : SubscriptionsAction
    data class SubmitSearch(val query: String) : SubscriptionsAction
    data class SelectChip(val chip: SubscriptionsChip) : SubscriptionsAction
    data object ShowChannels : SubscriptionsAction
    data object CloseChannels : SubscriptionsAction
    data object RetryChannels : SubscriptionsAction
    data object LoadMoreChannels : SubscriptionsAction
    data class OpenVideo(val videoId: String) : SubscriptionsAction
    data class OpenChannel(val channelId: String) : SubscriptionsAction
    /** null returns to the combined subscriptions feed. */
    data class SelectChannel(val channelId: String?) : SubscriptionsAction
    data class OpenMenu(val videoId: String) : SubscriptionsAction
    data class MenuSelected(val action: com.hhst.youtubelite.home.domain.FeedMenuAction) : SubscriptionsAction
    data class Destination(val tab: com.hhst.youtubelite.ui.components.MainTab) : SubscriptionsAction
    data object SignIn : SubscriptionsAction
    data object Manage : SubscriptionsAction
    data object VoiceSearch : SubscriptionsAction
    data object DismissVerification : SubscriptionsAction
    // --- Subscriptions additions ---
    data class ToggleWatched(val videoId: String) : SubscriptionsAction
    data class ToggleSection(val channelId: String, val section: String) : SubscriptionsAction
    /** Show a channel again: unhides all of its sections (Videos/Shorts/Playlists). */
    data class ShowChannel(val channelId: String) : SubscriptionsAction
    data class SetWindowDays(val days: Int, val channelId: String? = null) : SubscriptionsAction
    /** Top section filter: null = All sections, otherwise only that section. */
    data class SetSectionFilter(val section: SubsSection?) : SubscriptionsAction
    /** In-feed search text (title or channel name). Session-only. */
    data class SetSearchQuery(val query: String) : SubscriptionsAction
    /** Download all unwatched videos of one channel at once (loaded feed only). */
    data class DownloadAllUnwatched(val channelId: String) : SubscriptionsAction
    /** Download all unwatched videos of every channel in one group at once (mod.20 item 8, loaded feed only). */
    data class DownloadAllGroupUnwatched(val group: String) : SubscriptionsAction
    /** Open the dedicated Mod additions settings page (mod.4 shortcut). */
    data object OpenModSettings : SubscriptionsAction
    data object RetryPlaylists : SubscriptionsAction
    data class OpenPlaylist(val playlistId: String) : SubscriptionsAction
    data class OpenVerification(val challengeUrl: String) : SubscriptionsAction
    // --- Mod.16 additions ---
    /** Move a channel in the avatar strip to a new position (drag reorder). */
    data class MoveChannel(val channelId: String, val toIndex: Int) : SubscriptionsAction
    /** Toggle auto-download for one channel (from the Channels overlay). */
    data class ToggleAutoDownload(val channelId: String) : SubscriptionsAction
    /** Open the long-press sheet for a video (Watch Later / thumbnail / watched). */
    data class OpenLongPressMenu(val videoId: String) : SubscriptionsAction
    data object CloseLongPressMenu : SubscriptionsAction
    /** Save a video to Watch Later from the long-press sheet. */
    data class SaveWatchLater(val videoId: String) : SubscriptionsAction
    /** Show a video's thumbnail enlarged. */
    data class ViewThumbnail(val videoId: String) : SubscriptionsAction
    data object CloseThumbnail : SubscriptionsAction
    /** Open the Watch Later list. */
    data object OpenWatchLater : SubscriptionsAction
    // --- Mod.17 additions ---
    /** Filter the feed (and the avatar strip) to one group; null = all groups. */
    data class SelectGroup(val group: String?) : SubscriptionsAction
    // --- Mod.18 additions ---
    /** Mark these videos watched (bulk: all visible, or the multi-select). */
    data class MarkVideosWatched(val videoIds: List<String>) : SubscriptionsAction
    /** Mark videos published on these epoch days (inclusive) as watched;
     *  a video with unknown age is never marked. */
    data class MarkWatchedInRange(val startEpochDay: Long, val endEpochDay: Long) : SubscriptionsAction
    /** Filter the feed by video length; null = all lengths. */
    data class SetDurationFilter(val filter: com.hhst.youtubelite.subscriptions.additions.SubsDurationFilter?) : SubscriptionsAction
    /** Show the feed oldest-first (true) or newest-first (false). */
    data class SetOldestFirst(val oldestFirst: Boolean) : SubscriptionsAction
    /** Pin / unpin a channel in the avatar strip. */
    data class TogglePinChannel(val channelId: String) : SubscriptionsAction
    /** Opt a channel in / out of new-video notifications. */
    data class ToggleNotifyChannel(val channelId: String) : SubscriptionsAction
    /** Hide a channel until now + [days] (7 or 30). */
    data class SnoozeChannel(val channelId: String, val days: Int) : SubscriptionsAction
    /** End a channel's snooze at once (it returns to the feed). */
    data class UnsnoozeChannel(val channelId: String) : SubscriptionsAction
    /** Enter / leave multi-select mode. Leaving clears the selection. */
    data class SetSelectionMode(val enabled: Boolean) : SubscriptionsAction
    /** Toggle one video's selection in multi-select mode. */
    data class ToggleSelectVideo(val videoId: String) : SubscriptionsAction
    /** Queue a channel's unwatched videos and play the first one. */
    data class PlayAllUnwatched(val channelId: String) : SubscriptionsAction
    // --- Mod.20 additions ---
    /** Hide one video from the feed (long-press sheet); does NOT mark it watched. */
    data class HideVideo(val videoId: String) : SubscriptionsAction
    /** Block a channel: its videos vanish from the feed (and search). */
    data class BlockChannel(val channelId: String) : SubscriptionsAction
    /** Unblock a channel. */
    data class UnblockChannel(val channelId: String) : SubscriptionsAction
    // --- mod.65 suggestion 42: swipe actions on video cards ---
    /** A card swipe fired [actionIndex] (SwipeCardAction ordinal).
     *  [slotIndex] is the SwipePlaylistSlot ordinal (mod.71), so a
     *  playlist swipe knows which direction's playlist to save into
     *  even when both directions save to playlists. */
    data class SwipeCard(val videoId: String, val actionIndex: Int,
        val slotIndex: Int = 1) : SubscriptionsAction
    /** Undo the swipe action that just fired (immediate undo bar). */
    data class UndoSwipe(val videoId: String, val actionIndex: Int,
        val slotIndex: Int = 1) : SubscriptionsAction
}

object SubscriptionsLayout {
    fun columns(width: Float): Int = when {
        width < 528f -> 1
        width < 994f -> 2
        width < 1320f -> 3
        width < 1646f -> 4
        width < 1972f -> 5
        else -> 6
    }
    fun outerPadding(width: Float): Float = if (width < 528f) 0f else 16f
}
