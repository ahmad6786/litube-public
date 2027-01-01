package com.hhst.youtubelite.subscriptions.presentation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hhst.youtubelite.home.domain.AppendState
import com.hhst.youtubelite.home.domain.FeedMenuAction
import com.hhst.youtubelite.home.domain.FeedMenuKind
import com.hhst.youtubelite.home.domain.withMissingDisplayFrom
import com.hhst.youtubelite.subscriptions.data.SubscriptionsFilter
import com.hhst.youtubelite.subscriptions.data.SubscriptionsRepository
import com.hhst.youtubelite.subscriptions.data.SubscriptionsScenario
import com.hhst.youtubelite.subscriptions.data.subscriptionsSignedOutPrompt
import com.hhst.youtubelite.subscriptions.domain.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import com.hhst.youtubelite.R
import com.hhst.youtubelite.core.AppNotice
import com.hhst.youtubelite.core.YoutubeThumbnail

import com.hhst.youtubelite.core.ContinuationHistory
import com.hhst.youtubelite.subscriptions.additions.AutoDownloadStore
import com.hhst.youtubelite.subscriptions.additions.HiddenVideo
import com.hhst.youtubelite.subscriptions.additions.HiddenVideosStore
import com.hhst.youtubelite.subscriptions.additions.SnoozeStore
import com.hhst.youtubelite.subscriptions.additions.SubsBlockerStore
import com.hhst.youtubelite.subscriptions.additions.SubsNewVideoNotifier
import com.hhst.youtubelite.subscriptions.additions.WatchedStore
import com.hhst.youtubelite.subscriptions.additions.durationFilterOf
import com.hhst.youtubelite.subscriptions.additions.isAutoBlocked
import com.hhst.youtubelite.subscriptions.additions.publishedDate
import com.hhst.youtubelite.subscriptions.additions.fullyHiddenChannelIds
import com.hhst.youtubelite.subscriptions.additions.parseDurationSeconds
import com.hhst.youtubelite.subscriptions.additions.sectionOf
import com.hhst.youtubelite.subscriptions.additions.withinWindow

class SubscriptionsViewModel(
    private val repository: SubscriptionsRepository,
    private val savedState: SavedStateHandle,
    private val scenario: SubscriptionsScenario,
    private var signedIn: Boolean,
    private val saveRepository: com.hhst.youtubelite.saves.domain.SaveRepository? = null,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    // --- Subscriptions additions: all optional, null in fixtures/tests ---
    private val extensionManager: com.hhst.youtubelite.extension.ExtensionManager? = null,
    private val watchedStore: WatchedStore? = null,
    private val downloadRepository: com.hhst.youtubelite.downloader.data.DownloadRepository? = null,
    private val channelRepository: com.hhst.youtubelite.channel.domain.ChannelRepository? = null,
    private val snapshots: com.hhst.youtubelite.core.ContentSnapshots? = null,
    // --- Mod.16 additions: all optional, null in fixtures/tests ---
    /** Resume-position cache the player writes (read-only here, for the progress bar). */
    private val jsonCache: com.hhst.youtubelite.core.JsonCache? = null,
    /** Download engine entry point (auto-download enqueues through it). */
    private val downloadCoordinator: com.hhst.youtubelite.downloader.core.DownloadCoordinator? = null,
    /** User's download preferences (default config for auto-download). */
    private val downloadPrefs: com.hhst.youtubelite.downloader.core.DownloadPrefs? = null,
    /** Current network kind (auto-download Wi-Fi gate). */
    private val networkMonitor: com.hhst.youtubelite.downloader.io.NetworkMonitor? = null,
    /** Record of videos auto-download already tried. */
    private val autoDownloadStore: AutoDownloadStore? = null,
    // --- Mod.18 additions: all optional, null in fixtures/tests ---
    /** Channel snoozes (hide until an expiry, then return by themselves). */
    private val snoozeStore: SnoozeStore? = null,
    /** New-video notifications, fired from the feed-refresh path only. */
    private val newVideoNotifier: SubsNewVideoNotifier? = null,
    /** Player queue (Play all unwatched): the stock queue, enabled + filled. */
    private val queueRepository: com.hhst.youtubelite.player.QueueRepository? = null,
    // --- Mod.20 additions: all optional, null in fixtures/tests ---
    /** Videos hidden from the feed (long-press -> Hide video). */
    private val hiddenVideosStore: HiddenVideosStore? = null,
    /** Blocked channels + auto-block rules (keywords, views, language). */
    private val blockerStore: SubsBlockerStore? = null,
) : ViewModel() {
    private var downloadedIds: Set<String> = emptySet()
    /** Watch-progress fractions by video id (mod.16), read from the resume cache. */
    private val progressById = mutableMapOf<String, Float>()
    private var progressJob: Job? = null
    private var autoDownloadJob: Job? = null

    private val readChannels = savedState.get<ArrayList<String>>("readChannels").orEmpty().toMutableSet()
    private val _uiState = MutableStateFlow(
        SubscriptionsUiState(signedIn = signedIn, query = savedState[QUERY_KEY] ?: "",
            selectedChannel = savedState.get<String>("selectedChannelId")?.let { id ->
                SubscribedChannel(id, savedState["selectedChannelName"] ?: "", savedState["selectedChannelAvatar"] ?: "", "",
                    subscriptionParams = savedState["selectedChannelParams"])
            },
            overlay = when (savedState.get<String>("overlay")) {
                "search" -> SubscriptionsOverlay.Search
                "channels" -> SubscriptionsOverlay.Channels
                "menu" -> savedState.get<String>("menuItem")?.let { SubscriptionsOverlay.Menu(it) } ?: SubscriptionsOverlay.None
                else -> SubscriptionsOverlay.None
            },
            selectedChip = (SubscriptionsChip.entries.firstOrNull { it.name == savedState.get<String>("chip") } ?: SubscriptionsChip.All)
                .takeIf { SubscriptionsFilter.from(it) in repository.supportedFilters } ?: SubscriptionsChip.All,
            chips = repository.supportedFilters.map { it.chip },
            live = saveRepository != null,
            content = if (scenario == SubscriptionsScenario.Content) SubscriptionsContent.Loading
            else scenario.initialContent(subscriptionsSignedOutPrompt()))
    )
    val uiState: StateFlow<SubscriptionsUiState> = _uiState.asStateFlow()
    private val navigation = kotlinx.coroutines.channels.Channel<SubscriptionsNavigationRequest>(Channel.BUFFERED)
    val navigationRequests: kotlinx.coroutines.flow.Flow<SubscriptionsNavigationRequest> = navigation.receiveAsFlow()
    private val notices = kotlinx.coroutines.channels.Channel<AppNotice>(Channel.BUFFERED)
    val actionNotices: kotlinx.coroutines.flow.Flow<AppNotice> = notices.receiveAsFlow()
    /** Live save flow for the item menu; null in fixture builds where typed exits stay the seam. */
    val saveSheet = saveRepository?.let {
        com.hhst.youtubelite.saves.presentation.SaveSheetController(it, viewModelScope) { notice -> notices.trySend(notice) }
    }

    private var loadJob: Job? = null
    private var pageJob: Job? = null
    private var loadAllJob: Job? = null
    private var channelsJob: Job? = null
    /** Mod.31, mod.32: the walk that saves every channel logo (re-run until
     *  every known artwork URL has its bytes on the phone). */
    private var channelLogoJob: Job? = null
    private var menuJob: Job? = null
    private var menuRevision = 0L
    private var sessionEpoch = 0L
    val writes = com.hhst.youtubelite.core.WriteFeedback()
    private var feedbackJob: Job? = null
    private var generation = 0
    /** Channel reads follow the account, not the chip: a feed refresh never invalidates them. */
    private var channelsGeneration = 0
    private var channelsReadAt: Long? = null
    /** mod.60: last successful network feed load. Returning to the
     *  screen (e.g. after starting a download) used to refetch the
     *  whole window on every onResume, burning mobile data; now the
     *  on-open refresh only runs when the feed is stale. */
    private var feedLoadedAt: Long? = null
    private val feedContinuations = ContinuationHistory()
    private val channelContinuations = ContinuationHistory()

    fun onForeground() {
        if (scenario != SubscriptionsScenario.Content || channelsJob?.isActive == true) return
        if (channelsReadAt?.let { clock() - it in 0 until 60_000 } == true) return
        loadChannels(quiet = true)
    }

    /** Called from the Activity onResume: the app-open refresh (addition 4).
     *  Background behaviour is untouched — this only re-reads the feed, it
     *  does not start any background/scheduled work. When the toggle is off
     *  it behaves exactly like the stock onForeground() above. */
    fun onAppOpen() {
        refreshAdditions()
        onForeground()
        // mod.68: returning from the player lands here (onResume). The
        // feed itself may stay fresh for 30 minutes (mod.60), but the
        // watch-progress bars must reflect what was just watched at once,
        // without leaving the channel. Local cache read only, no network.
        (_uiState.value.content as? SubscriptionsContent.Feed)?.page?.items?.let {
            refreshProgress(it, force = true)
        }
        // Mod.32: the logo pass is retried on every app open (Wi-Fi only, and
        // rate-limited), not only from the directory load it used to skip.
        maybeSyncChannelLogos()
        val feedFresh = _uiState.value.content is SubscriptionsContent.Feed &&
            feedLoadedAt?.let { clock() - it in 0 until FEED_REFRESH_MIN_INTERVAL_MS } == true
        if (!feedFresh &&
            extensionManager?.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_REFRESH_ON_OPEN_ENABLED) != false
            && scenario == SubscriptionsScenario.Content && signedIn) {
            refresh(SubscriptionsFilter.from(_uiState.value.selectedChip))
        }
    }

    /** Re-read the additions toggles / window / hidden sections into state. */
    fun refreshAdditions() {
        val manager = extensionManager ?: return
        val channelId = _uiState.value.selectedChannel?.channelId
        val channels = (_uiState.value.channels as? SubscriptionsChannels.Ready)?.channels.orEmpty()
        val ids = (channels.map { it.channelId } + listOfNotNull(channelId)).distinct()
        val hidden = buildSet {
            for (id in ids) for (section in listOf("videos", "shorts", "playlists")) {
                if (manager.isSubsSectionHidden(id, section)) add("$id/$section")
            }
        }
        val windowDays = if (manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_WINDOW_ENABLED))
            manager.effectiveSubsWindowDays(channelId) else 0
        // Backfill names for channels hidden before names were recorded
        // (mod.1): Settings lists hidden channels by name, so a name stored
        // here is what lets an old hidden channel show up named there.
        for (channel in channels) {
            if (listOf("videos", "shorts", "playlists").any { manager.isSubsSectionHidden(channel.channelId, it) }
                && manager.subsHiddenChannelName(channel.channelId).isBlank()) {
                manager.setSubsHiddenChannelName(channel.channelId, channel.name)
            }
        }
        // Persist the full channel directory so Settings can list ALL
        // channels (the checklist) without loading the directory itself.
        // When the directory is fully loaded (no continuation), it
        // replaces what is stored, so unsubscribed channels drop out;
        // while it is still paginated, merge with what is stored so
        // channels from earlier visits survive. Sorted by name so the
        // checklist order is stable.
        if (channels.isNotEmpty()) {
            val ready = _uiState.value.channels as? SubscriptionsChannels.Ready
            val merged = if (ready?.nextKey == null) {
                channels.associate { it.channelId to it.name }
            } else {
                val stored = manager.subsChannelDirectory().toMap()
                stored + channels.associate { it.channelId to it.name }
            }
            manager.setSubsChannelDirectory(
                merged.entries.sortedBy { (_, name) -> name.lowercase() }.map { (id, name) -> id to name })
        }
        // Mod.19 item 3 (+ mod.21 fix, item 1): record channel avatar
        // URLs by NAME, so the Downloads grouping (which only knows the
        // name) can show the logo offline from the mod.16 disk cache.
        // Sources, in order: the directory avatars, then avatars from
        // the loaded feed items (author -> avatar — the feed's videos
        // already carry the per-channel avatar the stock avatar
        // directory resolved), then the selected channel — so a channel
        // whose directory thumbnail came back blank still gets a logo.
        // Recorded even when the directory hasn't loaded yet (feed-only),
        // and merged — never replacing — while the directory is still
        // paging: replace only once the directory is fully loaded, so a
        // feed-only write can never wipe stored directory avatars.
        // Prefetch the bytes (disk-first, network only on a miss, in
        // the background, RETRIED — the old single-shot prefetch
        // swallowed a transient failure and never tried again) so the
        // logo is already cached by the time Downloads shows it.
        val directoryAvatars = channels.filter { it.avatar.isNotBlank() }
            .associate { it.name to it.avatar }
        val avatarMap = directoryAvatars + feedAvatarMap().filterKeys { it !in directoryAvatars }
        if (avatarMap.isNotEmpty()) {
            val ready = _uiState.value.channels as? SubscriptionsChannels.Ready
            val storedAvatars = manager.subsChannelAvatars()
            // mod.52: a channel's avatar URL changes over time (YouTube rotates
            // it), and this used to replace the stored URL outright - including
            // the URL whose logo file is on disk, with one whose file does not
            // exist yet. That is how a logo that was showing disappeared while
            // the app was open. Keep the URL that has a saved file.
            manager.setSubsChannelAvatars(preferSavedLogo(storedAvatars, avatarMap))
            // Mod.31, fixed in mod.32: make sure EVERY subscribed channel's
            // logo is saved, not only the ones on a page that happened to
            // load. Wi-Fi only, retried until nothing is missing.
            // Only URLs not already recorded get prefetched: a repeat
            // refresh (e.g. a section toggle) must not re-launch the
            // fetch for every channel. Bytes for already-recorded URLs
            // are the Downloads warm-up's job (and YoutubeThumb retries
            // on display anyway).
            // Mod.27, mod.32: every recorded logo is saved in the permanent
            // logo store (ensureLogo returns at once when the file already
            // exists), so the Settings channel list and the Downloads avatars
            // show the logos offline, whatever happens to the shared cache.
            // mod.54: do NOT record the fresh name -> URL pairs before
            // fetching. YouTube rotates avatar URLs, and writing the new
            // URL into the index first replaced the URL whose logo file
            // was saved with one whose file did not exist yet; a kill
            // before the fetch finished (or a failed fetch) left the
            // index pointing at nothing, so the logo was a letter on the
            // next offline start - more channels every session. The pair
            // is recorded by the prefetch, only after the file is saved.
            prefetchChannelAvatars(avatarMap)
            // Mod.31, fixed in mod.32: make sure EVERY subscribed channel's
            // logo is saved, not only the ones on a page that happened to
            // load. Wi-Fi only, retried until nothing is missing.
            maybeSyncChannelLogos()
        }
        // Mod.17: channel groups. Assignments are read for every channel
        // the mod knows about (loaded channels + the persisted directory),
        // so a group survives even while the directory is still paging.
        val groups = manager.subsChannelGroups()
        // Mod.18: expired snoozes are cleared on load, so a channel
        // returns by itself when its 7/30 days are up — no manual step.
        // Only while the snooze toggle is on; off means no channel is
        // snoozed (the stored expiries stay, and apply again if it is
        // switched back on before they lapse).
        val snoozed = if (manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_SNOOZE_ENABLED)) {
            snoozeStore?.let { store ->
                store.clearExpired().associateWith { store.snoozeUntil(it) }
            }.orEmpty()
        } else emptyMap()
        _uiState.update {
            it.copy(
                sectionsEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_SECTIONS_ENABLED),
                windowEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_WINDOW_ENABLED),
                watchedEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_WATCHED_ENABLED),
                refreshOnOpenEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_REFRESH_ON_OPEN_ENABLED),
                hideWatchedEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_HIDE_WATCHED_ENABLED),
                loadAllEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_LOAD_ALL_ENABLED),
                autoLoadWindowEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_AUTO_LOAD_WINDOW),
                pillDesign = manager.subsPillDesign(),
                feedLayout = manager.subsFeedLayout(),
                windowDays = windowDays,
                hiddenSections = hidden,
                headerCollapsing = manager.subsHeaderCollapsing(),
                watchedIds = (watchedStore?.watchedIds().orEmpty() + downloadedIds),
                // Mod.16: channel order, auto-download, progress bar, unwatched count.
                channelOrder = manager.subsChannelOrder(),
                chronologicalFeed = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_CHRONOLOGICAL_FEED),
                reorderEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_CHANNEL_REORDER_ENABLED),
                // Mod.23: the section filter is remembered like the window;
                // "all" is stored explicitly, "videos" is the default.
                sectionFilter = manager.subsSectionFilter().takeIf { it != "all" }
                    ?.let { key -> com.hhst.youtubelite.subscriptions.additions.SubsSection.entries.firstOrNull { it.key == key } },
                autoDownloadEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_AUTO_DOWNLOAD_ENABLED),
                autoDownloadWifiOnly = manager.subsAutoDownloadNetwork() == 0,
                autoDownloadChannels = manager.subsAutoDownloadChannels(),
                progressEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_PROGRESS_ENABLED),
                unwatchedCountEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_UNWATCHED_COUNT_ENABLED),
                // Mod.17: channel groups. A selected group that was
                // deleted (or renamed) in Settings falls back to all.
                groupsEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_GROUPS_ENABLED),
                channelGroups = groups,
                groupOf = (channels.map { it.channelId } + manager.subsChannelDirectory().map { it.first })
                    .distinct()
                    .mapNotNull { id -> manager.subsGroupOf(id).takeIf { it.isNotBlank() }?.let { id to it } }
                    .toMap(),
                selectedGroup = it.selectedGroup?.takeIf { group -> group in groups },
                // Mod.18: bulk mark-as-watched, snooze, pins, duration
                // filter, new-video notifications, oldest-first, play
                // all, per-channel download quality. The duration filter
                // and oldest-first are session-only choices, so they are
                // kept (not reset) across refreshes.
                markWatchedEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_MARK_WATCHED_ENABLED),
                snoozeEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_SNOOZE_ENABLED),
                snoozedChannels = snoozed,
                pinChannelsEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_PIN_CHANNELS_ENABLED),
                pinnedChannels = manager.subsPinnedChannels(),
                durationFilterEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_DURATION_FILTER_ENABLED),
                newVideoNotifyEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_NEW_VIDEO_NOTIFY_ENABLED),
                notifyChannels = manager.subsNotifyChannels(),
                oldestFirstEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_OLDEST_FIRST_ENABLED),
                playAllEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_PLAY_ALL_ENABLED),
                channelQualityEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_CHANNEL_QUALITY_ENABLED),
                // Mod.20: hidden videos, Continue watching, video
                // blocker. The blocker toggle gates the rules here, in
                // one place: while it is off the state reads as
                // nothing-blocked, so every consumer below just uses
                // the state and the toggle needs no check of its own.
                hiddenVideoIds = hiddenVideosStore?.hiddenIds().orEmpty(),
                continueWatchingEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_CONTINUE_WATCHING_ENABLED),
                blockerEnabled = manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_BLOCKER_ENABLED),
                blockedChannels = if (manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_BLOCKER_ENABLED))
                    blockerStore?.blockedChannels().orEmpty() else emptyMap(),
                blockerKeywords = if (manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_BLOCKER_ENABLED))
                    blockerStore?.keywords().orEmpty() else emptyList(),
                blockerMinViews = if (manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_BLOCKER_ENABLED))
                    blockerStore?.minViews() ?: 0 else 0,
                blockerLanguage = if (manager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_BLOCKER_ENABLED))
                    blockerStore?.language().orEmpty() else "",
            )
        }
    }

    private fun cacheAccount(): String = runCatching {
        "subs-gen-" + com.hhst.youtubelite.data.media.MediaSession.snapshot().generation
    }.getOrElse { "subs" }

    private fun cacheQuery(channelId: String?): String =
        (channelId ?: "all") + "|" + _uiState.value.selectedChip.name

    /** Titles/thumbnails of a cached page, already window-filtered. Thumbnails
     *  themselves are bitmaps served by the existing YoutubeThumbnail cache. */
    private fun readCachedPage(channelId: String?): SubscriptionsPage? {
        val store = snapshots ?: return null
        val rows = runCatching {
            store.read("subscriptions", cacheAccount(), cacheQuery(channelId),
                com.hhst.youtubelite.home.domain.FeedItem.Video::class.java)
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val days = _uiState.value.windowDays
        val filtered = if (_uiState.value.windowEnabled && days > 0) rows.filter { withinWindow(it, days) } else rows
        if (filtered.isEmpty()) return null
        return SubscriptionsPage(filtered, (_uiState.value.channels as? SubscriptionsChannels.Ready)?.channels.orEmpty())
    }

    private fun writeCachedPage(page: SubscriptionsPage, channelId: String?) {
        val store = snapshots ?: return
        runCatching {
            store.write("subscriptions", cacheAccount(), cacheQuery(channelId),
                page.items, com.hhst.youtubelite.home.domain.FeedItem.Video::class.java)
        }
    }

    /**
     * Drag reorder (mod.16): move a channel to a new position in the
     * avatar strip. The stored order IS the strip order: on the first
     * move it is seeded from the strip as currently shown (server order,
     * fully hidden channels excluded — they have no strip row), then the
     * moved channel is placed at the drop index. Channels not in the
     * stored order (new subscriptions) go last, in server order.
     *
     * Mod.17: the drop index counts visible strip rows. With a group
     * selected the strip shows only that group, so the visible index is
     * translated into a position in the full order — before the channel
     * now sitting at that visible index, or after the last visible
     * channel when dropping at the end. The other groups' channels keep
     * their places; only the dragged channel moves.
     */
    private fun moveChannel(channelId: String, toIndex: Int) {
        val manager = extensionManager ?: return
        val ready = _uiState.value.channels as? SubscriptionsChannels.Ready ?: return
        val hidden = fullyHiddenChannelIds(_uiState.value.hiddenSections)
        val stripIds = ready.channels.filter { it.channelId !in hidden }.map { it.channelId }
        val stored = manager.subsChannelOrder()
        val current = if (stored.isEmpty()) stripIds
        else (stored.filter { it in stripIds } + stripIds.filter { it !in stored })
        val from = current.indexOf(channelId)
        if (from < 0) return
        val moved = current.toMutableList().apply { removeAt(from) }
        val group = _uiState.value.selectedGroup
        if (group == null) {
            moved.add(toIndex.coerceIn(0, moved.size), channelId)
        } else {
            val visible = moved.filter { _uiState.value.groupOf[it] == group }
            val target = toIndex.coerceIn(0, visible.size)
            if (target >= visible.size) {
                val last = visible.lastOrNull()
                moved.add(if (last == null) moved.size else moved.indexOf(last) + 1, channelId)
            } else {
                moved.add(moved.indexOf(visible[target]), channelId)
            }
        }
        manager.setSubsChannelOrder(pinnedFirst(moved))
        refreshAdditions()
    }

    /**
     * Pins first (mod.18): whatever the manual order says, pinned
     * channels stay ahead of unpinned ones in the strip. Applied after
     * a drag reorder, so dragging an unpinned channel above a pinned
     * one leaves it after the pinned block — the strip never shows a
     * pinned channel below an unpinned one.
     */
    private fun pinnedFirst(ids: List<String>): List<String> {
        if (extensionManager?.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_PIN_CHANNELS_ENABLED) != true) return ids
        val pinned = extensionManager?.subsPinnedChannels().orEmpty()
        if (pinned.isEmpty()) return ids
        return ids.filter { it in pinned } + ids.filter { it !in pinned }
    }

    /** Avatar URLs from the loaded feed (author -> avatar) plus the
     *  selected channel: the feed's videos already carry the
     *  per-channel avatar the stock avatar directory resolved, so a
     *  channel whose directory thumbnail came back blank still gets a
     *  logo in Downloads (mod.21 fix, item 1). */
    private fun feedAvatarMap(): Map<String, String> {
        val fromFeed = (_uiState.value.content as? SubscriptionsContent.Feed)?.page?.items
            .orEmpty()
            .mapNotNull { video -> video.avatar?.takeIf { it.isNotBlank() }?.let { video.author to it } }
            .toMap()
        val selected = _uiState.value.selectedChannel
        val fromSelected = if (selected != null && selected.name.isNotBlank() && selected.avatar.isNotBlank())
            mapOf(selected.name to selected.avatar) else emptyMap()
        return fromFeed + fromSelected.filterKeys { it !in fromFeed }
    }

    /**
     * Mod.31, fixed in mod.32: decides whether the logo pass should run now.
     *
     * Mod.32 fixed four things that left logos unsaved:
     *  - the pass bailed whenever the channel directory was loading, and its
     *    only caller was that very load, so in practice it almost never ran;
     *  - it ran once and never again, so a logo that failed once (or a channel
     *    whose artwork the server left blank that day) stayed unsaved forever;
     *  - a channel whose directory entry had no artwork URL had its already
     *    saved logo deleted by the "no longer subscribed" sweep;
     *  - nothing re-tried when the phone joined Wi-Fi with the app open.
     * It now runs on an unmetered connection whenever a known artwork URL has
     * no saved logo (or the first full walk never finished), at most once per
     * LOGO_PASS_RETRY_MS, and immediately on a network change.
     */
    private fun maybeSyncChannelLogos(force: Boolean = false) {
        val manager = extensionManager ?: return
        if (!signedIn) return
        if (channelLogoJob?.isActive == true) return
        val monitor = networkMonitor ?: return
        // mod.49: a logo is a few KB - any connection will do, only no network
        // holds the pass back.
        if (monitor.current() == com.hhst.youtubelite.downloader.io.NetworkKind.NONE) return
        val record = manager.subsChannelLogoUrls()
        val missing = manager.subsChannelDirectory().any { (id, _) ->
            record[id]?.let { !YoutubeThumbnail.hasLogo(it) } == true
        } || manager.subsChannelAvatars().values.any { it.isNotBlank() && !YoutubeThumbnail.hasLogo(it) }
        val firstPass = !manager.channelLogoPassDone()
        if (!firstPass && !missing) return
        val now = System.currentTimeMillis()
        val last = manager.channelLogoPassAt()
        if (!force && last > 0L && now - last < LOGO_PASS_RETRY_MS) return
        manager.setChannelLogoPassAt(now)
        channelLogoJob = viewModelScope.launch(Dispatchers.IO) { syncChannelLogos() }
    }

    /** Called from the Activity when the phone gains a network (mod.32): a
     *  pass that was waiting for Wi-Fi runs the moment Wi-Fi arrives. */
    fun onNetworkAvailable() = maybeSyncChannelLogos(force = true)

    /**
     * Mod.31, corrected in mod.32: one pass over the subscription directory so
     * every subscribed channel's logo is saved on the phone - not just the
     * channels on the first page. Only a walk that reached the end replaces the
     * stored directory and drops logos, and it drops one only for a channel id
     * that walk no longer contains. Progress is recorded even when the walk
     * stops early, so the next pass retries only what is still missing.
     */
    private suspend fun syncChannelLogos() {
        val manager = extensionManager ?: return
        val names = LinkedHashMap<String, String>()
        val avatars = LinkedHashMap<String, String>()
        val record = manager.subsChannelLogoUrls().toMutableMap()
        val storedAvatars = manager.subsChannelAvatars()
        val storedByName = storedAvatars.entries.associate { (name, url) -> name.trim().lowercase() to url }
        // Seed from what the app already knows, so logos saved before this
        // record existed (mod.31) are counted and never re-fetched.
        manager.subsChannelDirectory().forEach { (id, name) ->
            if (record[id].isNullOrBlank()) storedByName[name.trim().lowercase()]?.let { record[id] = it }
        }
        val seen = mutableSetOf<String>()
        // mod.50: every channel id the walk actually saw, whether or not its
        // entry carried a name. The sweep below used to key on the named ones
        // only, so a subscribed channel whose page entry came back without a
        // name had its saved logo deleted.
        val seenIds = mutableSetOf<String>()
        var cursor: String? = null
        var complete = false
        var pages = 0
        var pending = 0
        while (pages < MAX_LOGO_PASS_PAGES) {
            val page = try {
                repository.subscribedChannelsPage(cursor)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                break
            }
            page.channels.forEach { channel ->
                val id = channel.channelId
                if (id.isBlank()) return@forEach
                seenIds += id
                if (channel.name.isNotBlank()) names[id] = channel.name
                // The directory read leaves the artwork blank for some
                // channels. The URL recorded for that id earlier (or the
                // feed's avatar for its name) still points at the real logo,
                // so use it instead of treating the channel as artwork-less.
                val previous = record[id]
                val url = channel.avatar.takeIf { it.isNotBlank() }
                    ?: previous
                    ?: storedByName[channel.name.trim().lowercase()]
                if (url.isNullOrBlank()) return@forEach
                val saved = runCatching {
                    YoutubeThumbnail.ensureLogo(url, 256) &&
                        (channel.name.isBlank() ||
                            YoutubeThumbnail.ensureLogoForName(channel.name, url, 256))
                }.getOrDefault(false) && YoutubeThumbnail.hasLogo(url)
                if (!saved) {
                    // mod.54: keep pointing at the previous URL, whose file
                    // may already be saved. Recording the fresh URL before
                    // its file exists is what orphaned saved logos.
                    if (previous != null) {
                        record[id] = previous
                        if (channel.name.isNotBlank()) avatars[channel.name] = previous
                    }
                    pending += 1
                    return@forEach
                }
                record[id] = url
                if (channel.name.isNotBlank()) avatars[channel.name] = url
                // mod.51: the name -> logo pair goes to the on-disk index, so a
                // cold start with no network can still render it.
                if (channel.name.isNotBlank()) {
                    runCatching { YoutubeThumbnail.rememberLogoName(channel.name, url) }
                }
                // mod.54: the previous logo file is kept. It is a few KB,
                // another name may still point at it, and deleting saved
                // logos is exactly the failure being fixed.
            }
            val next = page.nextKey
            if (next.isNullOrBlank()) { complete = true; break }
            if (!seen.add(next)) break
            cursor = next
            pages += 1
            delay(LOGO_PASS_PAGE_PAUSE_MS)
        }
        // Keep what this pass achieved even when it stopped early.
        manager.setSubsChannelLogoUrls(record)
        if (!complete || names.isEmpty()) return
        manager.setSubsChannelDirectory(names.entries.sortedBy { it.value.lowercase() }.map { it.key to it.value })
        // Merge, never replace: the feed's avatars for channels the directory
        // left blank are still valid, and replacing dropped them (which also
        // made the Downloads avatar vanish).
        manager.setSubsChannelAvatars(preferSavedLogo(storedAvatars, avatars))
        // Only a complete walk knows the whole subscription list, so only it
        // may drop a logo - and only for a channel id it did not find.
        // mod.54: forget the record of channels the complete walk did not
        // find, but never delete their saved logo files. A walk that
        // misread the list used to delete real logos with it; an orphaned
        // few-KB file costs nothing and a returning channel finds its
        // logo still there.
        record.keys.filter { it !in seenIds }.forEach { gone ->
            record.remove(gone)
        }
        manager.setSubsChannelLogoUrls(record)
        if (pending == 0) manager.setChannelLogoPassDone()
    }

    /**
     * mod.52: merge a fresh name -> URL map over the stored one, but never
     * replace a URL that has a saved logo with one that does not. A rotated
     * avatar URL with no file behind it is what made a logo vanish mid-session.
     */
    private fun preferSavedLogo(
        stored: Map<String, String>,
        fresh: Map<String, String>,
    ): Map<String, String> {
        // mod.53: stored keys are normalised, fresh keys arrive raw
        // ("MrBeast"). Looking the raw name up missed, both entries were
        // written, and the rotated URL won on read-back - the exact vanish
        // mod.52 meant to stop. Merge on the normalised name.
        val out = LinkedHashMap<String, String>()
        for ((name, url) in stored) out[com.hhst.youtubelite.extension.normalizeChannelName(name)] = url
        for ((name, url) in fresh) {
            val key = com.hhst.youtubelite.extension.normalizeChannelName(name)
            val previous = out[key]
            out[key] = when {
                previous.isNullOrBlank() -> url
                previous == url -> url
                YoutubeThumbnail.hasLogo(previous) && !YoutubeThumbnail.hasLogo(url) -> previous
                else -> url
            }
        }
        return out
    }

    /** Prefetch channel-avatar bytes into the permanent logo store (mod.19
     *  item 3, mod.21 fix item 1, mod.32): disk-first via
     *  YoutubeThumbnail.ensureLogo, network only on a miss — and RETRIED, up
     *  to 3 attempts with the thumbnail layer's own backoff. The old
     *  single-shot prefetch swallowed a transient failure and never tried
     *  again, so a logo that failed once stayed a first-letter circle. */


    /** Prefetch channel-avatar bytes into the disk cache (mod.19 item 3,
     *  mod.21 fix item 1): disk-first via YoutubeThumbnail.await,
     *  network only on a miss — and RETRIED, up to 3 attempts with the
     *  thumbnail layer's own backoff. The old single-shot prefetch
     *  swallowed a transient failure and never tried again, so a logo
     *  that failed once stayed a first-letter circle. */
    private fun prefetchChannelAvatars(avatars: Map<String, String>) {
        val fresh = avatars.filterValues { it.isNotBlank() }
        if (fresh.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            fresh.forEach { (name, url) ->
                repeat(3) { attempt ->
                    try {
                        if (YoutubeThumbnail.ensureLogoForName(name, url, 256) &&
                            YoutubeThumbnail.hasLogoForName(name)) {
                            // mod.54: index only after the file is saved.
                            runCatching { YoutubeThumbnail.rememberLogoName(name, url) }
                            return@forEach
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Next attempt below; one failed fetch must not kill the rest.
                    }
                    if (attempt < 2) delay(YoutubeThumbnail.retryDelayMillis(url) ?: 1000L)
                }
            }
        }
    }

    /**
     * Watch-progress bar (mod.16): fill in FeedItem.Video.progress for the
     * loaded items from the same resume cache the player writes
     * (JsonCache, keyed by PlaybackProgress.cacheKey with the current
     * account owner), so the bar shows exactly what the player would
     * resume from — and opening the video again does resume from there
     * (stock REMEMBER_LAST_POSITION behaviour, unchanged). Positions
     * are stored per video (the cache key holds the video id) with the
     * stock 3-day TTL, so more than one video keeps its progress. Only
     * mid-roll positions are ever stored, so a fraction outside (0, 1)
     * is skipped. Read once per video per session (progressById) on feed
     * loads; [force] (mod.68, returning from the player) re-reads every
     * loaded video and replaces the bar — including clearing it when the
     * saved point is gone — so the card updates in place instead of
     * waiting for another channel/feed load. The cache read runs on IO
     * and never blocks the feed; it is a local read, no network.
     */
    private fun refreshProgress(
        items: List<com.hhst.youtubelite.home.domain.FeedItem.Video>,
        force: Boolean = false,
    ) {
        val cache = jsonCache ?: return
        // Mod.20 item 7: the Continue watching row reads the same
        // progress data as the bar, so the cache is read while either
        // toggle is on. The bar itself still only renders when its own
        // toggle is on (the card checks showProgress).
        if (!_uiState.value.progressEnabled && !_uiState.value.continueWatchingEnabled) return
        val known = synchronized(progressById) { progressById.keys.toSet() }
        val wanted = items
            .filter { (force || (it.progress == null && it.id !in known)) && !it.live }
            .mapNotNull { video -> parseDurationSeconds(video.duration)?.let { video.id to it } }
        if (wanted.isEmpty()) return
        progressJob = viewModelScope.launch(Dispatchers.IO) {
            val identity = runCatching { com.hhst.youtubelite.data.media.MediaSession.snapshot() }.getOrNull() ?: return@launch
            val owner = com.hhst.youtubelite.player.QueueOwner.from(identity.signedIn, identity.accountId, identity.onBehalfOfUser)
            val found = mutableMapOf<String, Float>()
            for ((id, durationSec) in wanted) {
                if (durationSec <= 0) continue
                val point = runCatching {
                    cache.get(com.hhst.youtubelite.player.engine.PlaybackProgress.cacheKey(id, owner.id),
                        com.hhst.youtubelite.player.engine.ResumePoint::class.java)
                }.getOrNull() ?: continue
                val positionMs = point.positionMs
                if (positionMs <= 0L) continue
                val fraction = (positionMs.toFloat() / (durationSec * 1000f)).coerceIn(0f, 1f)
                if (fraction > 0.01f && fraction < 0.99f) found[id] = fraction
            }
            if (found.isEmpty() && !force) return@launch
            synchronized(progressById) {
                if (force) wanted.forEach { (id, _) -> progressById.remove(id) }
                progressById.putAll(found)
            }
            val wantedIds = wanted.mapTo(mutableSetOf()) { it.first }
            _uiState.update { state ->
                val feed = state.content as? SubscriptionsContent.Feed ?: return@update state
                state.copy(content = feed.copy(page = feed.page.copy(items = feed.page.items.map { item ->
                    when {
                        item.id in found && (force || item.progress == null) ->
                            item.copy(progress = found[item.id])
                        // mod.68: forced re-read with no saved point left
                        // (seek back to start / finished) clears the bar.
                        force && item.id in wantedIds && item.progress != null ->
                            item.copy(progress = null)
                        else -> item
                    }
                })))
            }
        }
    }

    /**
     * Auto-download (mod.16): after a feed load, enqueue new videos from
     * the opted-in channels — unwatched, not live, inside the current
     * window, not already downloaded or queued, and not already tried
     * (the attempt record keeps a video Ahmad deleted from coming back).
     * The network gate runs first: Wi-Fi only (the default) enqueues
     * nothing on mobile data; those videos are simply picked up on the
     * next refresh once on Wi-Fi. Enqueueing only records the task — the
     * download engine resolves the streams and applies the user's own
     * download settings (quality, Wi-Fi-only) when the worker runs, so
     * nothing here fetches video data. Capped at 20 videos per run; a
     * run already in flight is not restarted (the next refresh picks up
     * what is left).
     */
    private fun maybeAutoDownload() {
        val coordinator = downloadCoordinator ?: return
        val prefs = downloadPrefs ?: return
        val monitor = networkMonitor ?: return
        val store = autoDownloadStore ?: return
        if (extensionManager == null) return
        val state = _uiState.value
        if (!state.autoDownloadEnabled || state.autoDownloadChannels.isEmpty()) return
        val feed = state.content as? SubscriptionsContent.Feed ?: return
        if (!com.hhst.youtubelite.downloader.io.DownloadNetworkPolicy.canTransfer(
                state.autoDownloadWifiOnly, monitor.current())) return
        if (autoDownloadJob?.isActive == true) return
        autoDownloadJob = viewModelScope.launch {
            val attempted = store.attemptedIds().toSet()
            val candidates = feed.page.items
                .filter { it.channelId in state.autoDownloadChannels && !it.live && it.id !in state.watchedIds && it.id !in attempted }
                // Mod.20: a hidden, blocked or auto-blocked video is
                // out of the feed, so it is never auto-downloaded either.
                .filter { it.id !in state.hiddenVideoIds }
                .filter { it.channelId !in state.blockedChannels }
                .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
                .filter { !state.windowEnabled || state.windowDays <= 0 || withinWindow(it, state.windowDays) }
                .distinctBy { it.id }
                .take(MAX_AUTO_DOWNLOAD_PER_RUN)
            if (candidates.isEmpty()) return@launch
            val repo = downloadRepository
            val existing = if (repo == null) emptySet() else runCatching {
                repo.transact {
                    candidates.mapNotNull { video ->
                        downloads(com.hhst.youtubelite.downloader.core.DownloadFilter(videoId = video.id))
                            .firstOrNull()?.task?.videoId
                    }.toSet()
                }
            }.getOrElse { emptySet() }
            val fresh = candidates.filter { it.id !in existing }
            if (fresh.isEmpty()) return@launch
            // Per-channel download quality (mod.18): a channel with its
            // own quality set downloads at that quality; the rest use
            // the user's default config, exactly as before.
            val baseConfig = runCatching { prefs.lastConfig() }
                .getOrElse { com.hhst.youtubelite.downloader.core.DownloadConfig() }
            fun configFor(video: com.hhst.youtubelite.home.domain.FeedItem.Video): com.hhst.youtubelite.downloader.core.DownloadConfig {
                val quality = if (extensionManager?.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_CHANNEL_QUALITY_ENABLED) == true)
                    extensionManager?.subsDownloadQualityFor(video.channelId).orEmpty() else ""
                return if (quality.isEmpty()) baseConfig
                else baseConfig.copy(videoQuality = quality, videoItagHint = null)
            }
            var queued = 0
            for (video in fresh) {
                val ok = runCatching {
                    coordinator.enqueue(
                        com.hhst.youtubelite.downloader.core.DownloadRequest(
                            videoId = video.id, title = video.title, author = video.author,
                            thumbnailUrl = video.artwork,
                            // mod.42: the feed already carries the channel's
                            // avatar; dropping it here is why an
                            // auto-downloaded row had no logo of its own and
                            // fell back to the name-keyed map.
                            avatarUrl = video.avatar,
                            config = configFor(video)),
                        java.util.UUID.randomUUID().toString())
                }.isSuccess
                if (ok) queued++
            }
            if (queued > 0) {
                store.markAttempted(fresh.map { it.id })
                notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_auto_downloaded, listOf(queued)))
            }
        }
    }

    /**
     * New-video notifications (mod.18): after a feed load, check the
     * loaded items for uploads the user has never seen from channels
     * they opted in — and notify once per channel that has any. This
     * runs on the same feed-refresh path as the mod.16 auto-download
     * check above (refresh + appended pages); no new background job,
     * nothing runs while the app is closed. The notifier records seen
     * ids itself, so a video only ever notifies on the first refresh
     * that shows it.
     */
    private fun maybeNotifyNewVideos() {
        val notifier = newVideoNotifier ?: return
        val state = _uiState.value
        if (!state.newVideoNotifyEnabled || state.notifyChannels.isEmpty()) return
        val feed = state.content as? SubscriptionsContent.Feed ?: return
        // Mod.20: a hidden, blocked or auto-blocked video never
        // notifies — it is already out of the feed, so a notification
        // about it would be wrong. The notifier still records the rest
        // as seen, so each video only ever notifies once.
        val visible = feed.page.items
            .filter { it.id !in state.hiddenVideoIds }
            .filter { it.channelId !in state.blockedChannels }
            .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
        notifier.checkAndNotify(visible, state.notifyChannels, state.watchedIds)
    }

    /** Completed downloads (phase COMPLETE + completion FULL) for these items.
     *  The download records themselves are never modified here. */
    private suspend fun computeDownloadedIds(items: List<com.hhst.youtubelite.home.domain.FeedItem.Video>): Set<String> {
        val repo = downloadRepository ?: return emptySet()
        return runCatching {
            val wanted = items.map { it.id }.toSet()
            repo.transact {
                downloads(com.hhst.youtubelite.downloader.core.DownloadFilter(
                    phases = setOf(com.hhst.youtubelite.downloader.core.DownloadPhase.COMPLETE),
                    // Mod.38: a download deleted from the device keeps its mark, so
                    // records removed from the list still count as downloaded.
                    includeRemoved = true))
            }.filter { snap ->
                snap.task.completion == com.hhst.youtubelite.downloader.core.CompletionKind.FULL &&
                    snap.task.videoId in wanted
            }.map { it.task.videoId }.toSet()
                // Mod.23 fix: a completed download marks the video watched in
                // the persistent store, so deleting the download removes the
                // file and its record only — the watched mark stays.
                .also { ids -> watchedStore?.markAllWatched(ids) }
        }.getOrElse { emptySet() }
    }

    private fun loadPlaylists(channelId: String) {
        val repo = channelRepository ?: return
        if (!_uiState.value.sectionsEnabled) return
        _uiState.update { it.copy(playlistsLoading = true, playlistsFailed = false) }
        viewModelScope.launch {
            try {
                val page = repo.playlists(channelId)
                _uiState.update { it.copy(playlists = page.playlists, playlistsLoading = false, playlistsFailed = false) }
            } catch (_: Exception) {
                _uiState.update { it.copy(playlistsLoading = false, playlistsFailed = true) }
            }
        }
    }

    init {
        refreshAdditions()
        // Paint the locally cached titles first (addition 2); the live load below replaces them.
        if (signedIn && scenario == SubscriptionsScenario.Content) {
            readCachedPage(_uiState.value.selectedChannel?.channelId)?.let { cached ->
                _uiState.update { it.copy(content = SubscriptionsContent.Feed(cached)) }
                refreshProgress(cached.items)
            }
        }
        when {
            !signedIn -> _uiState.update { it.copy(content = SubscriptionsContent.SignedOut(subscriptionsSignedOutPrompt())) }
            scenario == SubscriptionsScenario.Content -> {
                refresh(SubscriptionsFilter.from(_uiState.value.selectedChip))
                loadChannels()
            }
            else -> Unit
        }
    }

    private var sessionKey: Long? = savedState["subscriptionsSession"]

    fun updateSession(value: Boolean, key: Long? = null) {
        val changed = key != null && sessionKey != null && sessionKey != key
        sessionKey = key
        savedState["subscriptionsSession"] = key
        if (signedIn == value && !changed) return
        signedIn = value
        sessionEpoch++
        writes.reset()
        ++generation
        ++channelsGeneration
        loadJob?.cancel()
        pageJob?.cancel()
        loadAllJob?.cancel()
        channelsJob?.cancel()
        // Deferred menu reads and feedback writes from the previous session must not survive.
        menuJob?.cancel()
        feedbackJob?.cancel(); feedbackJob = null
        saveSheet?.resetSession()
        showOverlay(SubscriptionsOverlay.None)
        readChannels.clear()
        savedState["readChannels"] = arrayListOf<String>()
        saveSelectedChannel(null)
        _uiState.update { it.copy(signedIn = value, selectedChannel = null, channels = SubscriptionsChannels.Loading, verification = null, loadAllActive = false,
            content = SubscriptionsContent.SignedOut(subscriptionsSignedOutPrompt())) }
        if (value) {
            refresh(SubscriptionsFilter.from(uiState.value.selectedChip))
            loadChannels()
        }
    }

    fun onAction(action: SubscriptionsAction) {
        when (action) {
            is SubscriptionsAction.ToggleWatched -> {
                val store = watchedStore ?: return
                val nowWatched = store.toggle(action.videoId)
                val manual = store.watchedIds()
                _uiState.update { it.copy(watchedIds = manual + downloadedIds) }
                notices.trySend(AppNotice.LocalizedMessage(if (nowWatched) R.string.subs_notice_marked_watched else R.string.subs_notice_marked_unwatched))
            }
            // --- Mod.20 actions ---
            is SubscriptionsAction.HideVideo -> {
                // Hide a video (item 3): it leaves the feed at once, but
                // it is NOT marked watched — the WatchedStore is never
                // touched here, so restoring it brings it back as-is.
                val store = hiddenVideosStore ?: return
                val video = menuItem(action.videoId)
                store.hide(HiddenVideo(action.videoId, video?.title.orEmpty(),
                    video?.author.orEmpty(), video?.artwork.orEmpty()))
                refreshAdditions()
                notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_video_hidden))
            }
            is SubscriptionsAction.BlockChannel -> {
                // Block a channel (item 9): its videos vanish from the
                // feed at once. The name is recorded now, so the
                // management list can show it (the feed no longer does).
                val store = blockerStore ?: return
                val name = (_uiState.value.channels as? SubscriptionsChannels.Ready)?.channels
                    ?.firstOrNull { it.channelId == action.channelId }?.name
                    ?: _uiState.value.selectedChannel?.takeIf { it.channelId == action.channelId }?.name
                    ?: (_uiState.value.content as? SubscriptionsContent.Feed)?.page?.items
                        ?.firstOrNull { it.channelId == action.channelId }?.author
                    ?: ""
                store.blockChannel(action.channelId, name)
                refreshAdditions()
                notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_channel_blocked))
            }
            is SubscriptionsAction.UnblockChannel -> {
                blockerStore?.unblockChannel(action.channelId)
                refreshAdditions()
                notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_channel_unblocked))
            }
            // --- mod.65 suggestion 42: swipe actions + immediate undo ---
            is SubscriptionsAction.SwipeCard -> {
                when (com.hhst.youtubelite.extension.SwipeCardAction.of(action.actionIndex)) {
                    com.hhst.youtubelite.extension.SwipeCardAction.HIDE ->
                        onAction(SubscriptionsAction.HideVideo(action.videoId))
                    com.hhst.youtubelite.extension.SwipeCardAction.WATCHED ->
                        onAction(SubscriptionsAction.ToggleWatched(action.videoId))
                    com.hhst.youtubelite.extension.SwipeCardAction.WATCH_LATER ->
                        onAction(SubscriptionsAction.SaveWatchLater(action.videoId))
                    com.hhst.youtubelite.extension.SwipeCardAction.DOWNLOAD ->
                        navigation.trySend(SubscriptionsNavigationRequest.MenuAction(
                            action.videoId,
                            com.hhst.youtubelite.home.domain.FeedMenuAction.Download))
                    com.hhst.youtubelite.extension.SwipeCardAction.PLAYLIST -> {
                        // mod.71: save into this direction's playlist
                        // («التحميل لاحقًا» by default on the left),
                        // creating it fresh and empty on first need.
                        val manager = extensionManager
                        val repository = saveRepository
                        if (manager != null && repository != null) {
                            viewModelScope.launch {
                                try {
                                    val title = com.hhst.youtubelite.extension
                                        .SwipePlaylistRunner.save(manager, repository,
                                            com.hhst.youtubelite.extension
                                                .SwipePlaylistSlot.of(action.slotIndex),
                                            action.videoId)
                                    notices.trySend(AppNotice.LocalizedMessage(
                                        R.string.swipe_playlist_saved, listOf(title)))
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    notices.trySend(AppNotice.LocalizedMessage(
                                        R.string.swipe_playlist_failed))
                                }
                            }
                        }
                    }
                    com.hhst.youtubelite.extension.SwipeCardAction.NONE -> Unit
                }
            }
            is SubscriptionsAction.UndoSwipe -> {
                when (com.hhst.youtubelite.extension.SwipeCardAction.of(action.actionIndex)) {
                    com.hhst.youtubelite.extension.SwipeCardAction.HIDE -> {
                        hiddenVideosStore?.restore(action.videoId)
                        refreshAdditions()
                    }
                    com.hhst.youtubelite.extension.SwipeCardAction.WATCHED ->
                        onAction(SubscriptionsAction.ToggleWatched(action.videoId))
                    com.hhst.youtubelite.extension.SwipeCardAction.WATCH_LATER -> {
                        val repository = saveRepository
                        if (repository != null) viewModelScope.launch {
                            runCatching {
                                val playlistId = if (
                                    com.hhst.youtubelite.data.media.MediaSession.signedIn()
                                ) "WL" else "local:watch-later"
                                repository.setContaining(
                                    playlistId, action.videoId, contains = false)
                            }
                        }
                    }
                    com.hhst.youtubelite.extension.SwipeCardAction.PLAYLIST -> {
                        val manager = extensionManager
                        val repository = saveRepository
                        if (manager != null && repository != null) {
                            viewModelScope.launch {
                                runCatching {
                                    com.hhst.youtubelite.extension
                                        .SwipePlaylistRunner.undo(manager, repository,
                                            com.hhst.youtubelite.extension
                                                .SwipePlaylistSlot.of(action.slotIndex),
                                            action.videoId)
                                }
                            }
                        }
                    }
                    // Download only opened the download sheet; closing
                    // it is the undo, so there is nothing to reverse.
                    else -> Unit
                }
            }
            is SubscriptionsAction.ToggleSection -> {
                val manager = extensionManager ?: return
                val hidden = manager.isSubsSectionHidden(action.channelId, action.section)
                if (!hidden) {
                    // Remember the name now: Settings lists hidden channels
                    // by name, and it has no access to the channel directory.
                    val name = (_uiState.value.channels as? SubscriptionsChannels.Ready)?.channels
                        ?.firstOrNull { it.channelId == action.channelId }?.name
                        ?: _uiState.value.selectedChannel?.takeIf { it.channelId == action.channelId }?.name
                        ?: ""
                    manager.setSubsHiddenChannelName(action.channelId, name)
                }
                manager.setSubsSectionHidden(action.channelId, action.section, !hidden)
                refreshAdditions()
            }
            is SubscriptionsAction.ShowChannel -> {
                val manager = extensionManager ?: return
                var changed = false
                for (section in listOf("videos", "shorts", "playlists")) {
                    if (manager.isSubsSectionHidden(action.channelId, section)) {
                        manager.setSubsSectionHidden(action.channelId, section, false)
                        changed = true
                    }
                }
                if (changed) {
                    refreshAdditions()
                    notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_channel_shown))
                }
            }
            is SubscriptionsAction.SetWindowDays -> {
                val manager = extensionManager ?: return
                // 0 = All time. Globally it is stored as 0; per-channel 0
                // already means "use global", so All for one channel is -1.
                if (action.channelId.isNullOrBlank()) manager.setSubsWindowDays(action.days)
                else manager.setSubsWindowDaysFor(action.channelId, if (action.days == 0) -1 else action.days)
                refreshAdditions()
            }
            is SubscriptionsAction.SetSectionFilter -> {
                // Mod.23: whichever filter he picks stays the default next time.
                extensionManager?.setSubsSectionFilter(action.section?.key ?: "all")
                _uiState.update { it.copy(sectionFilter = action.section) }
            }
            // --- Mod.17: channel groups ---
            is SubscriptionsAction.SelectGroup -> {
                // Only a known group (or null = all groups) can be
                // selected; a stale name from a deleted group is ignored.
                val group = action.group?.takeIf { it in _uiState.value.channelGroups }
                _uiState.update { it.copy(selectedGroup = group) }
            }
            // --- Mod.18 actions ---
            is SubscriptionsAction.MarkVideosWatched -> {
                // Bulk mark-as-watched (all visible, or the multi-select):
                // every id is written to the same WatchedStore the
                // long-press toggle maintains, so the watched badge, the
                // hide-watched filter and the unwatched count all follow.
                val store = watchedStore ?: return
                val state = _uiState.value
                val ids = action.videoIds.filter { it.isNotBlank() }.distinct()
                    .ifEmpty {
                        // Nothing passed / nothing selected (mod.23): act on
                        // every video in the current feed, minus the ones the
                        // feed hides anyway.
                        val feed = state.content as? SubscriptionsContent.Feed
                        feed?.page?.items.orEmpty()
                            .filter { it.id !in state.hiddenVideoIds }
                            .filter { it.channelId !in state.blockedChannels }
                            .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
                            .map { it.id }
                            .distinct()
                    }
                if (ids.isEmpty()) return
                store.markAllWatched(ids)
                _uiState.update { it.copy(
                    watchedIds = store.watchedIds() + downloadedIds,
                    // After marking the selection, leave selection mode.
                    selectionMode = false, selectedVideoIds = emptySet()) }
                notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_marked_watched_count, listOf(ids.size)))
            }
            is SubscriptionsAction.MarkWatchedInRange -> {
                // Date-range mark-as-watched: only videos whose
                // publication date falls inside [start, end] (inclusive).
                // A video with unknown age has no date and is NOT marked.
                val store = watchedStore ?: return
                val state = _uiState.value
                val feed = state.content as? SubscriptionsContent.Feed ?: return
                val inRange = feed.page.items.filter { video ->
                    val day = publishedDate(video)?.toEpochDay() ?: return@filter false
                    day in action.startEpochDay..action.endEpochDay
                }
                    // Mod.20: hidden / blocked videos stay out of the
                    // bulk marking too — they are not in the feed.
                    .filter { it.id !in state.hiddenVideoIds }
                    .filter { it.channelId !in state.blockedChannels }
                    .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
                    .distinctBy { it.id }
                if (inRange.isEmpty()) {
                    notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_no_videos_in_range))
                    return
                }
                for (video in inRange) store.setWatched(video.id, true)
                _uiState.update { it.copy(watchedIds = store.watchedIds() + downloadedIds) }
                notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_marked_watched_count, listOf(inRange.size)))
            }
            is SubscriptionsAction.SetDurationFilter -> {
                _uiState.update { it.copy(durationFilter = action.filter) }
            }
            is SubscriptionsAction.SetOldestFirst -> {
                _uiState.update { it.copy(oldestFirst = action.oldestFirst) }
            }
            is SubscriptionsAction.TogglePinChannel -> {
                val manager = extensionManager ?: return
                val pinned = action.channelId !in _uiState.value.pinnedChannels
                manager.setSubsPinnedChannel(action.channelId, pinned)
                refreshAdditions()
                notices.trySend(AppNotice.LocalizedMessage(
                    if (pinned) R.string.subs_notice_pinned else R.string.subs_notice_unpinned))
            }
            is SubscriptionsAction.ToggleNotifyChannel -> {
                val manager = extensionManager ?: return
                val enabled = action.channelId !in _uiState.value.notifyChannels
                manager.setSubsNotifyChannel(action.channelId, enabled)
                refreshAdditions()
                val name = (_uiState.value.channels as? SubscriptionsChannels.Ready)?.channels
                    ?.firstOrNull { it.channelId == action.channelId }?.name.orEmpty()
                if (name.isNotBlank()) {
                    notices.trySend(AppNotice.LocalizedMessage(
                        if (enabled) R.string.subs_notice_notify_on else R.string.subs_notice_notify_off,
                        listOf(name)))
                }
            }
            is SubscriptionsAction.SnoozeChannel -> {
                val store = snoozeStore ?: return
                store.snooze(action.channelId, action.days)
                refreshAdditions()
                notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_snoozed))
            }
            is SubscriptionsAction.UnsnoozeChannel -> {
                val store = snoozeStore ?: return
                store.unsnooze(action.channelId)
                refreshAdditions()
                notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_unsnoozed))
            }
            is SubscriptionsAction.SetSelectionMode -> {
                _uiState.update { it.copy(
                    selectionMode = action.enabled,
                    selectedVideoIds = if (action.enabled) it.selectedVideoIds else emptySet()) }
            }
            is SubscriptionsAction.ToggleSelectVideo -> {
                _uiState.update { state ->
                    val selected = state.selectedVideoIds.toMutableSet()
                    if (!selected.add(action.videoId)) selected.remove(action.videoId)
                    state.copy(selectedVideoIds = selected)
                }
            }
            is SubscriptionsAction.PlayAllUnwatched -> {
                // Play all unwatched (one channel, one after another):
                // the channel's unwatched videos in the loaded feed, in
                // feed order (newest first), live streams excluded (a
                // live stream would stall the queue). They go into the
                // stock player queue — enabled first, exactly like the
                // page "Add to queue" path — and the first one opens, so
                // the player advances through the queue from there.
                val queue = queueRepository ?: return
                val state = _uiState.value
                val feed = state.content as? SubscriptionsContent.Feed
                val query = state.searchQuery.trim().lowercase()
                val hideShorts = extensionManager?.isEnabled(
                    com.hhst.youtubelite.extension.PreferenceKeys.ENABLE_HIDE_SHORTS) == true
                val unwatched = feed?.page?.items.orEmpty()
                    .filter { it.channelId == action.channelId && !it.live && it.id !in state.watchedIds }
                    // Mod.20: hidden / blocked videos are not queued.
                    .filter { it.id !in state.hiddenVideoIds }
                    .filter { it.channelId !in state.blockedChannels }
                    .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
                    .filterNot { hideShorts && it.short }
                    .filter { !state.windowEnabled || state.windowDays <= 0 || withinWindow(it, state.windowDays) }
                    .filter { query.isEmpty() || it.title.lowercase().contains(query) || it.author.lowercase().contains(query) }
                    .filter { state.sectionFilter == null || sectionOf(it) == state.sectionFilter }
                    .filter { state.durationFilter == null || durationFilterOf(it) == state.durationFilter }
                    .filter { "${it.channelId}/${sectionOf(it).key}" !in state.hiddenSections }
                    .filter { it.channelId !in state.snoozedChannels }
                    .distinctBy { it.id }
                    .take(MAX_PLAY_ALL)
                if (unwatched.isEmpty()) {
                    notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_no_unwatched))
                } else {
                    if (!queue.state.value.enabled) queue.setEnabled(true)
                    for (video in unwatched) {
                        queue.add(com.hhst.youtubelite.player.QueueItem(
                            videoId = video.id, title = video.title,
                            author = video.author, thumbnailUrl = video.artwork))
                    }
                    navigation.trySend(SubscriptionsNavigationRequest.Watch(unwatched.first().id))
                }
            }
            is SubscriptionsAction.SetSearchQuery -> {
                _uiState.update { it.copy(searchQuery = action.query) }
            }
            is SubscriptionsAction.DownloadAllUnwatched -> {
                // All unwatched videos of this channel in the loaded feed
                // (live streams excluded — they cannot be downloaded as
                // files). Sent as one batch through the download sheet, the
                // same confirmation flow as a single download.
                //
                // Window-scoped (mod.4 fix): the old code took every
                // unwatched item in the loaded feed, so on a channel whose
                // 30-day window showed ONE video it queued 60 — the whole
                // channel. Now it takes exactly the items the feed actually
                // shows for this channel: the current window, the section
                // filter, hidden sections, the search text, and the
                // hide-shorts setting — the same filters the screen's
                // visibleItems applies.
                val state = _uiState.value
                val feed = state.content as? SubscriptionsContent.Feed
                val query = state.searchQuery.trim().lowercase()
                val hideShorts = extensionManager?.isEnabled(
                    com.hhst.youtubelite.extension.PreferenceKeys.ENABLE_HIDE_SHORTS) == true
                val unwatched = feed?.page?.items.orEmpty()
                    .filter { it.channelId == action.channelId && !it.live && it.id !in state.watchedIds }
                    // Mod.20: hidden / blocked videos are not downloaded.
                    .filter { it.id !in state.hiddenVideoIds }
                    .filter { it.channelId !in state.blockedChannels }
                    .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
                    .filterNot { hideShorts && it.short }
                    .filter { !state.windowEnabled || state.windowDays <= 0 || withinWindow(it, state.windowDays) }
                    .filter { query.isEmpty() || it.title.lowercase().contains(query) || it.author.lowercase().contains(query) }
                    .filter { state.sectionFilter == null || sectionOf(it) == state.sectionFilter }
                    .filter { state.durationFilter == null || durationFilterOf(it) == state.durationFilter }
                    .filter { "${it.channelId}/${sectionOf(it).key}" !in state.hiddenSections }
                    .distinctBy { it.id }
                    .take(500)
                if (unwatched.isEmpty()) {
                    notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_no_unwatched))
                } else {
                    val name = (state.channels as? SubscriptionsChannels.Ready)?.channels
                        ?.firstOrNull { it.channelId == action.channelId }?.name
                        ?: state.selectedChannel?.takeIf { it.channelId == action.channelId }?.name
                        ?: unwatched.firstOrNull()?.author.orEmpty()
                    // mod.40: the channel avatar goes with every request, so a
                    // finished download can show it offline without a lookup.
                    val avatars = avatarByChannelId(state)
                    navigation.trySend(SubscriptionsNavigationRequest.DownloadAll(
                        action.channelId, name,
                        unwatched.map {
                            SubscriptionsNavigationRequest.DownloadAllVideo(it.id, it.title, it.author, it.artwork,
                                avatars[it.channelId])
                        }))
                }
            }
            is SubscriptionsAction.DownloadAllGroupUnwatched -> {
                // Download all for a whole group (mod.20 item 8): one
                // batch download of the unwatched videos of EVERY
                // channel in the group, through the download sheet.
                // The exact same filters and cap as the per-channel
                // batch above (window, section filter, hidden sections,
                // search text, hide-shorts, duration filter, and the
                // hidden/blocked exclusions) — only the channel
                // predicate changes, from one channel to the group's
                // channels. The per-channel button is untouched.
                val state = _uiState.value
                val feed = state.content as? SubscriptionsContent.Feed
                val query = state.searchQuery.trim().lowercase()
                val hideShorts = extensionManager?.isEnabled(
                    com.hhst.youtubelite.extension.PreferenceKeys.ENABLE_HIDE_SHORTS) == true
                val groupChannelIds = state.groupOf.filterValues { it == action.group }.keys
                val unwatched = feed?.page?.items.orEmpty()
                    .filter { it.channelId in groupChannelIds && !it.live && it.id !in state.watchedIds }
                    .filter { it.id !in state.hiddenVideoIds }
                    .filter { it.channelId !in state.blockedChannels }
                    .filter { !isAutoBlocked(it, state.blockerKeywords, state.blockerMinViews, state.blockerLanguage) }
                    .filterNot { hideShorts && it.short }
                    .filter { !state.windowEnabled || state.windowDays <= 0 || withinWindow(it, state.windowDays) }
                    .filter { query.isEmpty() || it.title.lowercase().contains(query) || it.author.lowercase().contains(query) }
                    .filter { state.sectionFilter == null || sectionOf(it) == state.sectionFilter }
                    .filter { state.durationFilter == null || durationFilterOf(it) == state.durationFilter }
                    .filter { "${it.channelId}/${sectionOf(it).key}" !in state.hiddenSections }
                    .distinctBy { it.id }
                    .take(500)
                if (unwatched.isEmpty()) {
                    notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_no_unwatched))
                } else {
                    val avatars = avatarByChannelId(state)
                    navigation.trySend(SubscriptionsNavigationRequest.DownloadAllGroup(
                        action.group,
                        unwatched.map {
                            SubscriptionsNavigationRequest.DownloadAllVideo(it.id, it.title, it.author, it.artwork,
                                avatars[it.channelId])
                        }))
                }
            }
            SubscriptionsAction.OpenModSettings ->
                navigation.trySend(SubscriptionsNavigationRequest.OpenModSettings)
            // --- Mod.16 actions ---
            is SubscriptionsAction.MoveChannel -> moveChannel(action.channelId, action.toIndex)
            is SubscriptionsAction.ToggleAutoDownload -> {
                val manager = extensionManager ?: return
                val enabled = action.channelId !in _uiState.value.autoDownloadChannels
                manager.setSubsAutoDownloadChannel(action.channelId, enabled)
                refreshAdditions()
                val name = (_uiState.value.channels as? SubscriptionsChannels.Ready)?.channels
                    ?.firstOrNull { it.channelId == action.channelId }?.name.orEmpty()
                if (name.isNotBlank()) {
                    notices.trySend(AppNotice.LocalizedMessage(
                        if (enabled) R.string.subs_notice_auto_download_on else R.string.subs_notice_auto_download_off,
                        listOf(name)))
                }
            }
            is SubscriptionsAction.OpenLongPressMenu -> _uiState.update { it.copy(longPressVideoId = action.videoId) }
            SubscriptionsAction.CloseLongPressMenu -> _uiState.update { it.copy(longPressVideoId = null) }
            is SubscriptionsAction.SaveWatchLater -> {
                _uiState.update { it.copy(longPressVideoId = null) }
                if (saveSheet != null) saveSheet.saveWatchLater(action.videoId)
                else navigation.trySend(SubscriptionsNavigationRequest.MenuAction(action.videoId, FeedMenuAction.WatchLater))
            }
            is SubscriptionsAction.ViewThumbnail -> _uiState.update { it.copy(longPressVideoId = null, thumbnailVideoId = action.videoId) }
            SubscriptionsAction.CloseThumbnail -> _uiState.update { it.copy(thumbnailVideoId = null) }
            SubscriptionsAction.OpenWatchLater -> navigation.trySend(SubscriptionsNavigationRequest.WatchLater)
            SubscriptionsAction.RetryPlaylists -> {
                _uiState.value.selectedChannel?.channelId?.let { loadPlaylists(it) }
            }
            is SubscriptionsAction.OpenPlaylist -> navigation.trySend(SubscriptionsNavigationRequest.Playlist(action.playlistId))
            SubscriptionsAction.Retry -> {
                refresh(SubscriptionsFilter.from(_uiState.value.selectedChip))
                loadChannels(quiet = true)
            }
            SubscriptionsAction.LoadNext -> loadNext()
            SubscriptionsAction.LoadAll -> loadAll()
            SubscriptionsAction.DismissVerification -> _uiState.update { it.copy(verification = null) }
            is SubscriptionsAction.OpenVerification -> navigation.trySend(SubscriptionsNavigationRequest.OpenVerification(action.challengeUrl))
            SubscriptionsAction.OpenSearch -> showOverlay(SubscriptionsOverlay.Search)
            SubscriptionsAction.CloseOverlay -> showOverlay(SubscriptionsOverlay.None)
            is SubscriptionsAction.QueryChanged -> {
                savedState[QUERY_KEY] = action.query
                _uiState.update { it.copy(query = action.query) }
            }
            is SubscriptionsAction.SubmitSearch -> {
                savedState[QUERY_KEY] = action.query
                showOverlay(SubscriptionsOverlay.None)
                _uiState.update { it.copy(query = action.query) }
                navigation.trySend(SubscriptionsNavigationRequest.Search(action.query))
            }
            is SubscriptionsAction.SelectChip -> {
                if (action.chip == _uiState.value.selectedChip ||
                    SubscriptionsFilter.from(action.chip) !in repository.supportedFilters) return
                savedState["chip"] = action.chip.name
                _uiState.update { it.copy(selectedChip = action.chip) }
                refresh(SubscriptionsFilter.from(action.chip))
            }
            SubscriptionsAction.ShowChannels -> {
                showOverlay(SubscriptionsOverlay.Channels)
                onForeground()
            }
            SubscriptionsAction.CloseChannels -> showOverlay(SubscriptionsOverlay.None)
            SubscriptionsAction.RetryChannels -> loadChannels()
            SubscriptionsAction.LoadMoreChannels -> loadMoreChannels()
            is SubscriptionsAction.OpenVideo -> navigation.trySend(SubscriptionsNavigationRequest.Watch(action.videoId))
            is SubscriptionsAction.OpenChannel -> navigation.trySend(SubscriptionsNavigationRequest.Channel(action.channelId))
            is SubscriptionsAction.SelectChannel -> selectChannel(action.channelId)
            is SubscriptionsAction.OpenMenu -> {
                showOverlay(SubscriptionsOverlay.Menu(action.videoId))
                loadMenu(action.videoId)
            }
            is SubscriptionsAction.MenuSelected -> {
                val videoId = (_uiState.value.overlay as? SubscriptionsOverlay.Menu)?.videoId
                showOverlay(SubscriptionsOverlay.None)
                if (videoId != null) when {
                    action.action in setOf(FeedMenuAction.Share, FeedMenuAction.Queue, FeedMenuAction.Download) ->
                        navigation.trySend(SubscriptionsNavigationRequest.MenuAction(videoId, action.action))
                    action.action in setOf(FeedMenuAction.NotInterested, FeedMenuAction.DontRecommend) && saveSheet != null ->
                        sendFeedback(videoId, action.action)
                    saveSheet == null ->
                        navigation.trySend(SubscriptionsNavigationRequest.MenuAction(videoId, action.action))
                    action.action == FeedMenuAction.WatchLater -> saveSheet.saveWatchLater(videoId)
                    action.action == FeedMenuAction.SaveToPlaylist -> saveSheet.open(videoId)
                    else -> Unit
                }
            }
            is SubscriptionsAction.Destination -> {
                if (action.tab == com.hhst.youtubelite.ui.components.MainTab.Subscriptions) return
                navigation.trySend(SubscriptionsNavigationRequest.Destination(action.tab))
            }
            SubscriptionsAction.SignIn -> navigation.trySend(SubscriptionsNavigationRequest.SignIn)
            SubscriptionsAction.Manage -> navigation.trySend(SubscriptionsNavigationRequest.Manage)
            SubscriptionsAction.VoiceSearch -> navigation.trySend(SubscriptionsNavigationRequest.VoiceSearch)
        }
    }

    private fun saveSelectedChannel(channel: SubscribedChannel?) {
        savedState["selectedChannelId"] = channel?.channelId
        savedState["selectedChannelName"] = channel?.name
        savedState["selectedChannelAvatar"] = channel?.avatar
        savedState["selectedChannelParams"] = channel?.subscriptionParams
    }

    private fun selectChannel(channelId: String?) {
        if (!signedIn || channelId == _uiState.value.selectedChannel?.channelId) return
        val channels = _uiState.value.channels as? SubscriptionsChannels.Ready
        val channel = if (channelId == null) null else channels?.channels?.firstOrNull { it.channelId == channelId } ?: return
        if (channel != null) readChannels.add(channel.channelId)
        savedState["readChannels"] = ArrayList(readChannels)
        saveSelectedChannel(channel)
        savedState["chip"] = SubscriptionsChip.All.name
        showOverlay(SubscriptionsOverlay.None)
        _uiState.update { state ->
            state.copy(selectedChannel = channel?.copy(hasNewContent = false), selectedChip = SubscriptionsChip.All,
                verification = null,
                // Mod.17: a channel opened from outside its group (e.g.
                // from the Channels overlay while a group is active)
                // clears the group filter instead of showing an empty
                // feed for a channel that is not in that group.
                selectedGroup = if (channel == null) state.selectedGroup
                    else state.selectedGroup?.takeIf { it == state.groupOf[channel.channelId] },
                channels = channels?.copy(channels = channels.channels.map {
                    if (it.channelId == channelId) it.copy(hasNewContent = false) else it
                }) ?: state.channels)
        }
        refreshAdditions()
        if (channel != null) loadPlaylists(channel.channelId)
        else _uiState.update { it.copy(playlists = emptyList(), playlistsLoading = false, playlistsFailed = false) }
        refresh(SubscriptionsFilter.All)
    }

    private fun showOverlay(next: SubscriptionsOverlay) {
        menuRevision++
        menuJob?.cancel()
        savedState["overlay"] = when (next) {
            SubscriptionsOverlay.None -> "none"
            SubscriptionsOverlay.Search -> "search"
            SubscriptionsOverlay.Channels -> "channels"
            is SubscriptionsOverlay.Menu -> "menu"
        }
        savedState["menuItem"] = (next as? SubscriptionsOverlay.Menu)?.videoId
        // Deferred-menu header state only exists while a menu is open.
        _uiState.update {
            it.copy(overlay = next,
                menuLoading = it.menuLoading && next is SubscriptionsOverlay.Menu,
                menuFailed = it.menuFailed && next is SubscriptionsOverlay.Menu)
        }
    }

    private fun loadChannels(quiet: Boolean = false) {
        if (!signedIn) return
        channelsJob?.cancel()
        val request = ++channelsGeneration
        val previous = _uiState.value.channels.takeIf { quiet && it is SubscriptionsChannels.Ready }
        if (previous == null) _uiState.update { it.copy(channels = SubscriptionsChannels.Loading) }
        channelsJob = viewModelScope.launch {
            try {
                val page = repository.subscribedChannelsPage()
                if (request == channelsGeneration) {
                    channelContinuations.clear()
                    channelsReadAt = clock()
                    _uiState.update { it.copy(channels = readyChannels(emptyList(), page)) }
                    refreshAdditions()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (request == channelsGeneration) {
                    channelsReadAt = clock()
                    _uiState.update { it.copy(channels = previous ?: SubscriptionsChannels.Failed) }
                }
            }
        }
    }

    /** Repeated channel id updates unread in place instead of duplicating; updated-first stays stable per group. */
    private fun loadMoreChannels() {
        // Quiet refresh still paints the old directory, but its cursor belongs to that old read.
        if (channelsJob?.isActive == true) return
        val ready = _uiState.value.channels as? SubscriptionsChannels.Ready ?: return
        val cursor = ready.nextKey ?: return
        if (ready.append == AppendState.Loading) return
        val request = channelsGeneration
        _uiState.update { it.copy(channels = ready.copy(append = AppendState.Loading)) }
        channelsJob = viewModelScope.launch {
            try {
                val page = repository.subscribedChannelsPage(cursor)
                if (request != channelsGeneration) return@launch
                val nextKey = channelContinuations.nextAfter(cursor, page.nextKey)
                _uiState.update {
                    val current = it.channels as? SubscriptionsChannels.Ready ?: return@update it
                    it.copy(channels = readyChannels(current.channels, page.copy(nextKey = nextKey)))
                }
                // Mod.21 fix, item 1: paged-in channels get their avatars
                // recorded too — refreshAdditions used to run only on the
                // first directory page, so channels past page one never
                // reached the Downloads avatar map.
                refreshAdditions()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (request == channelsGeneration) _uiState.update {
                    val current = it.channels as? SubscriptionsChannels.Ready ?: return@update it
                    it.copy(channels = current.copy(append = AppendState.Failed))
                }
            }
        }
    }

    /** Unread flags OR-merge per channel id; updated channels lead. */
    private fun readyChannels(loaded: List<SubscribedChannel>, page: ChannelDirectoryPage): SubscriptionsChannels.Ready {
        val byId = LinkedHashMap<String, SubscribedChannel>(loaded.size + page.channels.size)
        loaded.forEach { byId[it.channelId] = it }
        page.channels.forEach { next ->
            val previous = byId[next.channelId]
            byId[next.channelId] = if (previous == null) next
            else previous.copy(hasNewContent = previous.hasNewContent || next.hasNewContent)
        }
        // Keep the consumed marker hidden while an in-flight/stale directory still reports it;
        // once the server clears it, a subsequent new update can badge again.
        page.channels.groupBy { it.channelId }.forEach { (id, entries) ->
            if (entries.none { it.hasNewContent }) readChannels.remove(id)
        }
        savedState["readChannels"] = ArrayList(readChannels)
        val merged = byId.values.map { if (it.channelId in readChannels) it.copy(hasNewContent = false) else it }
            .sortedByDescending { it.hasNewContent }
        return SubscriptionsChannels.Ready(merged, page.nextKey, AppendState.Idle)
    }

    private fun refresh(filter: SubscriptionsFilter) {
        if (!signedIn) return
        refreshAdditions()
        loadJob?.cancel()
        pageJob?.cancel()
        loadAllJob?.cancel()
        val request = ++generation
        val channel = _uiState.value.selectedChannel
        _uiState.update { it.copy(content = SubscriptionsContent.Loading, menuLoading = false, menuFailed = false, loadAllActive = false) }
        loadJob = viewModelScope.launch {
            try {
                val page = if (channel == null) repository.subscriptions(filter)
                    else repository.channelSubscriptions(channel, filter)
                if (request == generation) {
                    feedContinuations.clear()
                    feedLoadedAt = clock()
                    downloadedIds = computeDownloadedIds(page.items)
                    writeCachedPage(page, channel?.channelId)
                    _uiState.update { state ->
                        state.copy(content = SubscriptionsContent.Feed(page),
                            watchedIds = (watchedStore?.watchedIds().orEmpty() + downloadedIds))
                    }
                    refreshProgress(page.items)
                    maybeAutoDownload()
                    maybeNotifyNewVideos()
                    // A filter can empty the first page while the server keeps going.
                    continuePastEmptyPage(autoLoads = 0)
                    // Mod.30: with its toggle on, the whole selected window is
                    // fetched right away, so he never has to tap "Load more".
                    // Off (default) keeps exactly the old behaviour.
                    if (_uiState.value.autoLoadWindowEnabled) loadAll(automatic = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: com.hhst.youtubelite.data.media.MediaException) {
                if (request == generation) _uiState.update { it.copy(
                    content = SubscriptionsContent.Failed,
                    verification = com.hhst.youtubelite.core.trafficChallenge(error) ?: it.verification) }
            } catch (_: Exception) {
                if (request == generation) _uiState.update { it.copy(content = SubscriptionsContent.Failed) }
            }
        }
    }

    /**
     * Retries once with the current identity after RESULT_OK — never automatically on another
     * failure, so no request loop can form.
     */
    fun verificationCompleted(challengeUrl: String? = _uiState.value.verification?.challengeUrl) {
        if (challengeUrl == null || _uiState.value.verification?.challengeUrl != challengeUrl) return
        _uiState.update { it.copy(verification = null) }
        notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_verification_finished))
        refresh(SubscriptionsFilter.from(_uiState.value.selectedChip))
    }

    private fun loadNext(autoLoads: Int = MAX_EMPTY_AUTO_LOADS, automatic: Boolean = false) {
        // A Load-all chain owns the feed while it runs: a single
        // LoadNext tap in the middle would fetch the same page twice.
        if (_uiState.value.loadAllActive) return
        pageJob = viewModelScope.launch { loadNextPage(autoLoads, automatic) }
    }

    /**
     * Load-all (mod.8): keep fetching pages of the current view until
     * the server has no more (nextKey == null) — one tap loads the
     * whole selected window at once. Manual only: nothing here runs on
     * scroll or on open. It only displays videos in the feed; it never
     * downloads anything. Stops on the first failed page (the footer
     * then offers retry), on an empty feed past the automatic
     * empty-page bound (the empty state offers Load more there), at
     * the window boundary (mod.10: once a fetched page holds no video
     * inside the selected window, the chain stops instead of fetching
     * the rest of the feed — a 30-day window loads its ~40 videos,
     * not the whole 523-video feed; "All" has no boundary and still
     * loads everything), and when the view changes (generation moves
     * on).
     *
     * Progressive (mod.9): after each page the chain pauses briefly
     * (LOAD_ALL_PAGE_PAUSE_MS) so the UI can paint the appended videos
     * and the user can scroll them while the next page loads. Without
     * the pause the chain hammered pages back-to-back — the list never
     * settled and scrolling froze until the whole window was in. The
     * chain still loads the whole window eventually, just page by page
     * like YouTube, instead of all-at-once-blocking.
     */
    private fun loadAll(automatic: Boolean = false) {
        val feed = _uiState.value.content as? SubscriptionsContent.Feed ?: return
        // The button's own toggle gates the manual tap only; the automatic
        // chain (mod.30) is gated by its own toggle, checked by the caller.
        if (!automatic && !_uiState.value.loadAllEnabled) return
        if (_uiState.value.loadAllActive || feed.page.nextKey == null || feed.append == AppendState.Loading) return
        // Guard rail (mod.30): the automatic chain stops after this many pages
        // even if the window is huge, so one open cannot page forever. The
        // footer then offers "Load more" for the rest.
        val pageCap = if (automatic) MAX_AUTO_LOAD_PAGES else Int.MAX_VALUE
        val request = generation
        _uiState.update { it.copy(loadAllActive = true) }
        loadAllJob = viewModelScope.launch {
            try {
                var pages = 0
                while (request == generation && pages < pageCap) {
                    val current = _uiState.value.content as? SubscriptionsContent.Feed ?: break
                    if (current.page.nextKey == null) break
                    if (!loadNextPage(autoLoads = MAX_EMPTY_AUTO_LOADS, automatic = false)) break
                    pages += 1
                    if ((_uiState.value.content as? SubscriptionsContent.Feed)?.page?.items?.isEmpty() == true) break
                    // Let the appended page paint — and the user scroll
                    // it — before fetching the next one (see KDoc above).
                    // Cancellable: a refresh or view change cancels the
                    // chain here, and the finally below clears the flag.
                    delay(if (automatic) AUTO_LOAD_PAGE_PAUSE_MS else LOAD_ALL_PAGE_PAUSE_MS)
                }
            } finally {
                if (request == generation) _uiState.update { it.copy(loadAllActive = false) }
            }
        }
    }

    /**
     * One page fetch, suspending until it finishes — the shared step
     * behind a manual LoadNext tap, the automatic empty-page
     * continuations, and the Load-all chain. Returns true only when
     * the load succeeded and the server still has another page.
     */
    private suspend fun loadNextPage(autoLoads: Int, automatic: Boolean): Boolean {
        val current = _uiState.value.content as? SubscriptionsContent.Feed ?: return false
        if (current.page.nextKey == null || current.append == AppendState.Loading) return false
        if (automatic && autoLoads > MAX_EMPTY_AUTO_LOADS) return false
        val request = generation
        val filter = SubscriptionsFilter.from(_uiState.value.selectedChip)
        val channel = _uiState.value.selectedChannel
        _uiState.update { it.copy(content = current.copy(append = AppendState.Loading)) }
        try {
            val page = if (channel == null) repository.subscriptions(filter, current.page.nextKey)
                else repository.channelSubscriptions(channel, filter, current.page.nextKey)
            if (request != generation) return false
            val nextKey = feedContinuations.nextAfter(current.page.nextKey, page.nextKey)
            // Window boundary (mod.10): the server feed is newest-first
            // and its pagination has no window concept, so a Load-all
            // chain used to fetch the whole feed (523 videos for a
            // 30-day window that only shows 40). Once a whole fetched
            // page holds no video inside the selected window, every
            // later page is older still — the chain has reached the
            // window end and must stop. Unknown-age items count as
            // in-window (withinWindow keeps them), so a page of only
            // unknown-age items never stops the chain. Only for a
            // finite window; "All" (days <= 0) or window off keeps
            // loading everything.
            val windowDays = _uiState.value.windowDays
            val crossedWindowEnd = _uiState.value.windowEnabled && windowDays > 0 &&
                page.items.isNotEmpty() && page.items.none { withinWindow(it, windowDays) }
            var combinedEmpty = true
            downloadedIds = downloadedIds + computeDownloadedIds(page.items)
            _uiState.update { state ->
                val existing = (state.content as? SubscriptionsContent.Feed)?.page ?: return@update state
                val unique = linkedMapOf<String, com.hhst.youtubelite.home.domain.FeedItem.Video>()
                (existing.items + page.items).forEach { row ->
                    unique[row.id] = unique[row.id]?.withMissingDisplayFrom(row) ?: row
                }
                val combined = unique.values.toList()
                combinedEmpty = combined.isEmpty()
                state.copy(content = SubscriptionsContent.Feed(existing.copy(
                    items = combined,
                    nextKey = nextKey,
                ), emptyAutoLoads = if (combinedEmpty) autoLoads else 0),
                    watchedIds = (watchedStore?.watchedIds().orEmpty() + downloadedIds))
            }
            refreshProgress(page.items)
            maybeAutoDownload()
            maybeNotifyNewVideos()
            if (combinedEmpty) {
                // The continuation already fetched ahead; report what is
                // left after it, so a Load-all chain does not re-fetch —
                // including a window boundary crossed by that fetch.
                return continuePastEmptyPage(autoLoads)
            }
            return nextKey != null && !crossedWindowEnd
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: com.hhst.youtubelite.data.media.MediaException) {
            if (request == generation) _uiState.update { state ->
                val existing = state.content as? SubscriptionsContent.Feed ?: return@update state
                state.copy(content = existing.copy(append = AppendState.Failed),
                    verification = com.hhst.youtubelite.core.trafficChallenge(error) ?: state.verification)
            }
            return false
        } catch (_: Exception) {
            if (request == generation) _uiState.update { state ->
                val existing = state.content as? SubscriptionsContent.Feed ?: return@update state
                state.copy(content = existing.copy(append = AppendState.Failed))
            }
            return false
        }
    }

    /**
     * Keeps reading when a filter emptied the page. Automatic stops at [MAX_EMPTY_AUTO_LOADS];
     * past that the screen offers Load more; a manual load always fetches one page per tap.
     * Runs inside the caller's job now (it used to launch its own), so a
     * refresh or a view change cancels the continuation with the load.
     * Returns whether the caller should keep loading: false when there
     * is nothing left (no next page, too many empty continuations, a
     * failed fetch) or the window boundary was crossed (mod.10).
     */
    private suspend fun continuePastEmptyPage(autoLoads: Int): Boolean {
        val feed = _uiState.value.content as? SubscriptionsContent.Feed ?: return false
        if (feed.page.items.isEmpty() && feed.page.nextKey != null) return loadNextPage(autoLoads = autoLoads + 1, automatic = true)
        return false
    }

    private fun menuItem(videoId: String): com.hhst.youtubelite.home.domain.FeedItem.Video? =
        (_uiState.value.content as? SubscriptionsContent.Feed)?.page?.items?.firstOrNull { it.id == videoId }

    /**
     * Reads the open card's get_panel so feedback rows carry real tokens; cards with inline
     * tokens return unchanged; nothing is preloaded for unopened menus.
     */
    private fun loadMenu(videoId: String) {
        val video = menuItem(videoId) ?: return
        if (!_uiState.value.live || !signedIn) return
        if (sessionKey != null && video.feedbackGeneration != sessionKey) return
        menuJob?.cancel()
        val revision = ++menuRevision
        val requestGeneration = generation
        val requestSession = sessionEpoch
        fun ownsMenu() = revision == menuRevision && requestGeneration == generation && requestSession == sessionEpoch
        if (video.menuEndpoint == null) {
            _uiState.update { it.copy(menuLoading = false, menuFailed = false) }
            return
        }
        _uiState.update { it.copy(menuLoading = true, menuFailed = false) }
        menuJob = viewModelScope.launch {
            try {
                val resolved = repository.menu(video)
                currentCoroutineContext().ensureActive()
                if (!ownsMenu()) return@launch
                _uiState.update { current ->
                    if ((current.overlay as? SubscriptionsOverlay.Menu)?.videoId != videoId) return@update current
                    if (sessionKey != null && resolved.feedbackGeneration != sessionKey) return@update current
                    val feed = current.content as? SubscriptionsContent.Feed ?: return@update current.copy(menuLoading = false)
                    current.copy(menuLoading = false, content = feed.copy(page = feed.page.copy(
                        items = feed.page.items.map { item ->
                            if (item.id == videoId) item.copy(notInterestedToken = resolved.notInterestedToken,
                                dontRecommendToken = resolved.dontRecommendToken,
                                feedbackGeneration = resolved.feedbackGeneration) else item
                        })))
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                _uiState.update { current ->
                    if (!ownsMenu() || (current.overlay as? SubscriptionsOverlay.Menu)?.videoId != videoId) current
                    else current.copy(menuLoading = false, menuFailed = true)
                }
            }
        }
    }

    private fun sendFeedback(videoId: String, action: FeedMenuAction) {
        if (feedbackJob?.isActive == true) return
        val video = menuItem(videoId)?.takeIf { sessionKey != null && it.feedbackGeneration == sessionKey } ?: return
        val token = when (action) {
            FeedMenuAction.NotInterested -> video.notInterestedToken
            FeedMenuAction.DontRecommend -> video.dontRecommendToken
            else -> null
        }
        if (token.isNullOrBlank()) return
        val request = generation
        val requestSession = sessionEpoch
        fun ownsFeedback() = request == generation && requestSession == sessionEpoch
        showOverlay(SubscriptionsOverlay.None)
        feedbackJob = writes.launch(viewModelScope) {
            try {
                repository.feedback(video, action)
                currentCoroutineContext().ensureActive()
                if (!ownsFeedback()) return@launch
                _uiState.update { state ->
                    val feed = state.content as? SubscriptionsContent.Feed ?: return@update state
                    state.copy(content = feed.copy(page = feed.page.copy(items = feed.page.items.filterNot {
                        it.id == videoId || action == FeedMenuAction.DontRecommend &&
                            video.channelId.isNotBlank() && it.channelId == video.channelId
                    })))
                }
                notices.trySend(AppNotice.LocalizedMessage(R.string.subs_notice_removed_from_recommendations))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: com.hhst.youtubelite.watch.domain.SignInRequiredException) { if (ownsFeedback()) notices.trySend(AppNotice.SignIn) }
            catch (error: Exception) { if (ownsFeedback()) notices.trySend(com.hhst.youtubelite.diagnostics.writeFailureNotice(
                "subscriptions_feedback_${action.name.lowercase()}", error,
                mapOf("video_id" to videoId, "channel_id" to video.channelId),
                message = "Couldn't update recommendations. Try again.")) }
        }
    }

    val menuKind: FeedMenuKind = FeedMenuKind.Video

    companion object {
        /** mod.60: minimum gap between on-open feed refreshes. */
        const val FEED_REFRESH_MIN_INTERVAL_MS = 30 * 60_000L
        private const val QUERY_KEY = "subscriptions_query"
        /** Extra pages an empty filtered feed may auto-fetch before it asks. */
        private const val MAX_EMPTY_AUTO_LOADS = 3
        /** Mod.31: page cap for the full logo pass (about 100 channels a page). */
        private const val MAX_LOGO_PASS_PAGES = 40
        /** Mod.31: pause between logo-pass pages, so it never hammers the server. */
        private const val LOGO_PASS_PAGE_PAUSE_MS = 200L
        /** Mod.32: how long before a pass that still has missing logos may run
         *  again. Keeps a logo that keeps failing from re-walking the whole
         *  directory on every refresh, while still healing by itself. */
        private const val LOGO_PASS_RETRY_MS = 10L * 60L * 1000L
        /** Mod.30: page cap for the automatic whole-window load (about 20 videos a page). */
        private const val MAX_AUTO_LOAD_PAGES = 20
        /** Mod.30: a slightly longer pause between automatic pages, so the list keeps painting. */
        private const val AUTO_LOAD_PAGE_PAUSE_MS = 250L
        /** Pause between pages of a Load-all chain (mod.9): lets the UI
         *  paint the appended page and the user scroll it before the
         *  next page is fetched, so scrolling stays smooth. */
        private const val LOAD_ALL_PAGE_PAUSE_MS = 150L
        /** Auto-download (mod.16): most videos enqueued in one run. */
        private const val MAX_AUTO_DOWNLOAD_PER_RUN = 20
        /** Play all unwatched (mod.18): most videos queued at once —
         *  the player queue itself caps at 50 (QueueRepository). */
        private const val MAX_PLAY_ALL = 50
    }
}

/**
 * mod.40: channelId -> channel avatar for whatever channel list is loaded.
 * The download sheet hands a request per video and the download keeps the
 * avatar, so a finished download shows the right channel picture offline
 * instead of relying on a name-keyed map that only exists while the
 * Subscriptions screen is in memory.
 */
private fun avatarByChannelId(state: com.hhst.youtubelite.subscriptions.domain.SubscriptionsUiState): Map<String, String> {
    val channels = (state.channels as? com.hhst.youtubelite.subscriptions.domain.SubscriptionsChannels.Ready)
        ?.channels.orEmpty()
    val selected = state.selectedChannel?.let { listOf(it) }.orEmpty()
    return (channels + selected)
        .mapNotNull { channel -> channel.avatar.takeIf { it.isNotBlank() }?.let { channel.channelId to it } }
        .toMap()
}
