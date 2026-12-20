package com.hhst.youtubelite.settings.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.hhst.youtubelite.R
import com.hhst.youtubelite.core.AppLocale
import com.hhst.youtubelite.extension.ExportChannelsRow
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.subscriptions.additions.HiddenVideosStore
import com.hhst.youtubelite.subscriptions.additions.SubsBlockerStore
import com.hhst.youtubelite.subscriptions.presentation.SubsBlockerSettingsSection
import com.hhst.youtubelite.subscriptions.presentation.SubsHiddenVideosSection
import com.hhst.youtubelite.settings.domain.SettingsPage
import com.hhst.youtubelite.ui.design.AppIconButton
import com.hhst.youtubelite.ui.design.AppIcon
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens
import com.hhst.youtubelite.ui.theme.AppAppearance
import com.hhst.youtubelite.ui.theme.ThemeMode

@Composable
fun SettingsScreen(
    page: SettingsPage,
    preferences: Map<String, Boolean>,
    notificationsEnabled: Boolean,
    onNavigate: (SettingsPage) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onAbout: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onAdvanced: (() -> Unit)? = null,
    onSelectTheme: (ThemeMode) -> Unit = {},
    onSelectLanguage: (String) -> Unit = {},
) {
    Column(modifier.fillMaxSize().background(DesignTokens.Background).testTag("settings-screen")) {
        SettingsTopBar(stringResource(when (page) {
            SettingsPage.Home -> R.string.settings_title
            SettingsPage.General -> R.string.settings_general
            SettingsPage.Playback -> R.string.settings_playback
            SettingsPage.Notifications -> R.string.settings_notifications
            SettingsPage.ModAdditions -> R.string.settings_group_mod_additions
        }), onBack)
        // Mod additions tabs (mod.20 item 15): the tab bar sits above
        // the scrolling content, so it stays reachable without scrolling
        // the whole page. The selected tab is session-only.
        var modTab by remember { mutableStateOf(0) }
        if (page == SettingsPage.ModAdditions) ModAdditionsTabBar(modTab) { modTab = it }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Column(Modifier.align(Alignment.TopCenter).widthIn(max = 720.dp).fillMaxWidth().fillMaxHeight()
                .verticalScroll(rememberScrollState()).testTag("settings-page-${page.argument}")) {
                when (page) {
                    SettingsPage.Home -> SettingsHome(onNavigate, onAbout, onAdvanced)
                    SettingsPage.General -> GeneralSettings(preferences, onToggle, onSelectTheme, onSelectLanguage)
                    SettingsPage.Playback -> PlaybackSettings(preferences, onToggle)
                    SettingsPage.Notifications -> NotificationSettings(notificationsEnabled, onOpenNotificationSettings)
                    SettingsPage.ModAdditions -> ModAdditionsSettings(preferences, onToggle, onSelectLanguage, modTab)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private val SettingsPage.title: String
    @Composable get() = when (this) {
        SettingsPage.Home -> stringResource(R.string.settings_title)
        SettingsPage.General -> stringResource(R.string.settings_general)
        SettingsPage.Playback -> stringResource(R.string.settings_playback)
        SettingsPage.Notifications -> stringResource(R.string.settings_notifications)
        SettingsPage.ModAdditions -> stringResource(R.string.settings_group_mod_additions)
    }

@Composable
private fun SettingsTopBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(DesignTokens.TopBarHeight).testTag("settings-topbar"),
        verticalAlignment = Alignment.CenterVertically) {
        AppIconButton(AppIcon.Back, stringResource(R.string.a11y_back), diameter = 48.dp, onClick = onBack)
        AppText(title, Modifier.padding(end = 16.dp), size = 20, line = 28, weight = FontWeight.Medium)
    }
}

@Composable
private fun SettingsHome(onNavigate: (SettingsPage) -> Unit, onAbout: () -> Unit, onAdvanced: (() -> Unit)?) {
    SettingsGroup(stringResource(R.string.settings_group_preferences))
    SettingsRow(stringResource(R.string.settings_general), stringResource(R.string.settings_general_summary), tag = "settings-row-general") {
        onNavigate(SettingsPage.General)
    }
    // Mod additions (mod.4): its own page, right under General — it used
    // to live inside General and got lost there.
    SettingsRow(stringResource(R.string.settings_group_mod_additions), stringResource(R.string.settings_mod_additions_summary),
        tag = "settings-row-mod-additions") {
        onNavigate(SettingsPage.ModAdditions)
    }
    SettingsRow(stringResource(R.string.settings_playback), stringResource(R.string.settings_playback_summary), tag = "settings-row-playback") {
        onNavigate(SettingsPage.Playback)
    }
    SettingsRow(stringResource(R.string.settings_notifications), stringResource(R.string.settings_notifications_summary), tag = "settings-row-notifications") {
        onNavigate(SettingsPage.Notifications)
    }
    if (onAdvanced != null) SettingsRow(stringResource(R.string.settings_advanced),
        stringResource(R.string.settings_advanced_summary), tag = "settings-row-advanced", onClick = onAdvanced)
    SettingsGroup(stringResource(R.string.settings_group_about))
    SettingsRow(stringResource(R.string.settings_about_title), stringResource(R.string.settings_about_summary),
        tag = "settings-row-about", onClick = onAbout)
}

/**
 * Storage (mod.40): what the app keeps on the phone, store by store, with a
 * clear action for each. The two permanent stores - channel logos and pinned
 * download thumbnails - live in filesDir and "Clear cache" on the About screen
 * deliberately keeps them; this is where he can see their count and size and
 * drop them on purpose. The browsing cache is the thumbnail disk cache.
 *
 * The sizes are read off the disk on the IO dispatcher, then again after a
 * clear, so the rows always show what is actually there.
 */
@Composable
private fun GeneralSettings(
    preferences: Map<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onSelectLanguage: (String) -> Unit,
) {
    SettingsGroup(stringResource(R.string.settings_group_appearance))
    var themeDialog by remember { mutableStateOf(false) }
    var languageDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    SettingsRow(stringResource(R.string.settings_theme),
        value = stringResource(when (AppAppearance.mode) {
            ThemeMode.System -> R.string.settings_theme_system
            ThemeMode.Light -> R.string.settings_theme_light
            ThemeMode.Dark -> R.string.settings_theme_dark
        }), tag = "settings-row-theme", onClick = { themeDialog = true })
    SettingsRow(stringResource(R.string.settings_language),
        value = when (AppLocale.tag(context)) {
            "" -> stringResource(R.string.settings_language_system)
            else -> AppLocale.OPTIONS.firstOrNull { it.first == AppLocale.tag(context) }?.second
                ?: java.util.Locale.forLanguageTag(AppLocale.tag(context)).displayName
        },
        tag = "settings-row-language", onClick = { languageDialog = true })
    SettingsGroup(stringResource(R.string.settings_group_feed))
    SettingsToggle(stringResource(R.string.settings_hide_shorts), stringResource(R.string.settings_hide_shorts_summary),
        PreferenceKeys.ENABLE_HIDE_SHORTS, preferences, onToggle)
    SettingsGroup(stringResource(R.string.settings_group_privacy))
    SettingsToggle(stringResource(R.string.settings_private_browsing), stringResource(R.string.settings_private_browsing_summary),
        PreferenceKeys.PRIVATE_BROWSING, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_data_saver), stringResource(R.string.settings_data_saver_summary),
        PreferenceKeys.DATA_SAVER, preferences, onToggle)
    if (themeDialog) RadioDialog(
        title = stringResource(R.string.settings_theme),
        options = ThemeMode.entries.map { mode ->
            stringResource(when (mode) {
                ThemeMode.System -> R.string.settings_theme_system
                ThemeMode.Light -> R.string.settings_theme_light
                ThemeMode.Dark -> R.string.settings_theme_dark
            }) to (mode == AppAppearance.mode)
        },
        tag = "theme-dialog",
        onSelect = { index -> onSelectTheme(ThemeMode.entries[index]); themeDialog = false },
        onDismiss = { themeDialog = false })
    if (languageDialog) RadioDialog(
        title = stringResource(R.string.settings_language),
        options = AppLocale.OPTIONS.map { (tag, label) ->
            (if (tag.isEmpty()) stringResource(R.string.settings_language_system) else label) to (tag == AppLocale.tag(context))
        },
        tag = "language-dialog",
        onSelect = { index -> onSelectLanguage(AppLocale.OPTIONS[index].first); languageDialog = false },
        onDismiss = { languageDialog = false })
}

/**
 * Mod additions (mod.4): every option the mod adds to the app, on its own
 * page outside General — inside General they got lost. Same toggles, same
 * preference keys and behaviour as before; only the place moved.
 *
 * Mod.20 item 15: the page is organised into TABS instead of one long
 * scrolling page — one tab per group: Language, Subscriptions, Channels,
 * Appearance, Downloads. The tab bar lives above the scrolling content
 * (see SettingsScreen), so it stays reachable. The selected tab is
 * session-only. Every row from the old layout is kept, same keys, same
 * behaviour; only the layout changed.
 * (The in-app mod updater lives in About, not here, so there is no
 * Updates group on this page.)
 */
@Composable
private fun ModAdditionsSettings(preferences: Map<String, Boolean>, onToggle: (String, Boolean) -> Unit,
                                 onSelectLanguage: (String) -> Unit = {}, tab: Int = 0) {
    when (tab) {
        0 -> {
            // Language (mod.12): Arabic by default, English on demand — the
            // whole app UI follows this choice (see AppLocale).
            SettingsGroup(stringResource(R.string.settings_group_language))
            ModLanguageRow(onSelectLanguage)
        }
        1 -> ModAdditionsSubscriptionsTab(preferences, onToggle)
        2 -> {
            SubsChannelsChecklistSection()
            // Export channel list (mod.20 item 5): save all subscribed
            // channels as a text file.
            ExportChannelsRow()
        }
        3 -> {
            SettingsGroup(stringResource(R.string.settings_group_appearance))
            // Atlas order #2 (16/17): design (current/glass), pure-black
            // AMOLED and accent colour. They apply at once through the
            // theme's preference listener.
            DesignRow()
            SettingsToggle(stringResource(R.string.settings_amoled), stringResource(R.string.settings_amoled_summary),
                PreferenceKeys.AMOLED_ENABLED, preferences, onToggle)
            AccentRow()
            HeaderBehaviorRow()
            PillDesignRow()
            FeedLayoutRow()
            FontSizeRow()
        }
        4 -> {
            // Downloads group (mod.8): how the Downloads screen organises
            // downloaded videos — grouped by channel / playlist / series, or
            // the plain flat list.
            SettingsGroup(stringResource(R.string.settings_group_downloads))
            SettingsToggle(stringResource(R.string.settings_subs_downloads_grouped), stringResource(R.string.settings_subs_downloads_grouped_summary),
                PreferenceKeys.SUBS_DOWNLOADS_GROUPED_ENABLED, preferences, onToggle)
            SettingsToggle(stringResource(R.string.settings_subs_channel_quality), stringResource(R.string.settings_subs_channel_quality_summary),
                PreferenceKeys.SUBS_CHANNEL_QUALITY_ENABLED, preferences, onToggle)
            if (preferences[PreferenceKeys.SUBS_CHANNEL_QUALITY_ENABLED] != false) ChannelQualityRow()
            // Auto-download followed playlists (mod.20 item 10): next to
            // the other download rows.
            SettingsToggle(stringResource(R.string.settings_subs_followed_playlist_autodownload), stringResource(R.string.settings_subs_followed_playlist_autodownload_summary),
                PreferenceKeys.SUBS_FOLLOWED_PLAYLIST_AUTODOWNLOAD_ENABLED, preferences, onToggle)
            // Atlas order #2 (18): auto-download on app open, opt-in
            // (off by default), with its own network policy.
            SettingsToggle(stringResource(R.string.settings_app_open_autodownload), stringResource(R.string.settings_app_open_autodownload_summary),
                PreferenceKeys.APP_OPEN_AUTODOWNLOAD_ENABLED, preferences, onToggle)
            if (preferences[PreferenceKeys.APP_OPEN_AUTODOWNLOAD_ENABLED] == true) {
                AppOpenAutoDownloadNetworkRow()
            }
        }
        5 -> ModAdditionsPlayerTab(preferences, onToggle)
        // mod.64 third batch: backup folder/preview, OPML, widget, shortcuts.
        6 -> Mod64BackupExtras(preferences, onToggle)
        // mod.65 fourth (last) batch: swipe actions, app lock, start
        // screen, manual Wi-Fi sync.
        7 -> Mod65ControlExtras(preferences, onToggle)
    }
}

/**
 * Mod additions tabs (mod.20 item 15): one tab per group on the Mod
 * additions page. Horizontally scrollable, so all five tabs fit on a
 * narrow screen; the selected tab is a filled pill.
 */
@Composable
private fun ModAdditionsTabBar(selectedTab: Int, onSelect: (Int) -> Unit) {
    val labels = listOf(
        R.string.settings_group_language,
        R.string.settings_group_subscriptions,
        R.string.subs_channels,
        R.string.settings_group_appearance,
        R.string.settings_group_downloads,
        R.string.settings_group_player,
        R.string.settings_group_backup_extras,
        R.string.settings_group_control_extras)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
        .padding(horizontal = 8.dp, vertical = 8.dp).testTag("mod-additions-tabs")) {
        labels.forEachIndexed { index, res ->
            val selected = index == selectedTab
            Box(Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(16.dp))
                .background(if (selected) DesignTokens.Link else DesignTokens.Surface)
                .clickable { onSelect(index) }
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .testTag("mod-tab-$index"),
                contentAlignment = Alignment.Center) {
                AppText(stringResource(res), size = 14, line = 20,
                    color = if (selected) Color.White else DesignTokens.Secondary)
            }
        }
    }
}

/** The Subscriptions tab: every Subscriptions toggle, then the hidden-videos list and the blocker settings. */
@Composable
private fun ModAdditionsSubscriptionsTab(preferences: Map<String, Boolean>, onToggle: (String, Boolean) -> Unit) {
    SettingsGroup(stringResource(R.string.settings_group_subscriptions))
    SettingsToggle(stringResource(R.string.settings_subs_sections), stringResource(R.string.settings_subs_sections_summary),
        PreferenceKeys.SUBS_SECTIONS_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_window), stringResource(R.string.settings_subs_window_summary),
        PreferenceKeys.SUBS_WINDOW_ENABLED, preferences, onToggle)
    SubsWindowDaysRow()
    SettingsToggle(stringResource(R.string.settings_subs_watched), stringResource(R.string.settings_subs_watched_summary),
        PreferenceKeys.SUBS_WATCHED_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_hide_watched), stringResource(R.string.settings_subs_hide_watched_summary),
        PreferenceKeys.SUBS_HIDE_WATCHED_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_refresh_on_open), stringResource(R.string.settings_subs_refresh_on_open_summary),
        PreferenceKeys.SUBS_REFRESH_ON_OPEN_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_load_all), stringResource(R.string.settings_subs_load_all_summary),
        PreferenceKeys.SUBS_LOAD_ALL_ENABLED, preferences, onToggle)
    // Mod.30: fill the whole selected window by itself, so he never has to
    // keep tapping "Load more". Off by default: it spends more data.
    SettingsToggle(stringResource(R.string.settings_subs_auto_load_window), stringResource(R.string.settings_subs_auto_load_window_summary),
        PreferenceKeys.SUBS_AUTO_LOAD_WINDOW, preferences, onToggle)
    // Reorder + auto-download + progress bar + unwatched count (mod.16).
    SettingsToggle(stringResource(R.string.settings_subs_channel_reorder), stringResource(R.string.settings_subs_channel_reorder_summary),
        PreferenceKeys.SUBS_CHANNEL_REORDER_ENABLED, preferences, onToggle)
    // Chronological feed (mod.27): every channel's videos in one list sorted
    // by publish date, like YouTube; off restores the per-channel grouped feed.
    SettingsToggle(stringResource(R.string.settings_subs_chronological_feed), stringResource(R.string.settings_subs_chronological_feed_summary),
        PreferenceKeys.SUBS_CHRONOLOGICAL_FEED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_auto_download), stringResource(R.string.settings_subs_auto_download_summary),
        PreferenceKeys.SUBS_AUTO_DOWNLOAD_ENABLED, preferences, onToggle)
    AutoDownloadNetworkRow()
    // Nightly auto-download + channel groups (mod.17).
    SettingsToggle(stringResource(R.string.settings_subs_nightly_download), stringResource(R.string.settings_subs_nightly_download_summary),
        PreferenceKeys.SUBS_NIGHTLY_DOWNLOAD_ENABLED, preferences, onToggle)
    // Periodic refresh in background (mod.20 item 1): next to the
    // nightly job — the other background refresh.
    SettingsToggle(stringResource(R.string.settings_subs_periodic_refresh), stringResource(R.string.settings_subs_periodic_refresh_summary),
        PreferenceKeys.SUBS_PERIODIC_REFRESH_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_channel_groups), stringResource(R.string.settings_subs_channel_groups_summary),
        PreferenceKeys.SUBS_GROUPS_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_progress), stringResource(R.string.settings_subs_progress_summary),
        PreferenceKeys.SUBS_PROGRESS_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_unwatched_count), stringResource(R.string.settings_subs_unwatched_count_summary),
        PreferenceKeys.SUBS_UNWATCHED_COUNT_ENABLED, preferences, onToggle)
    // Continue watching row (mod.20 item 7): the row of unfinished
    // videos at the top of Subscriptions.
    SettingsToggle(stringResource(R.string.settings_subs_continue_watching), stringResource(R.string.settings_subs_continue_watching_summary),
        PreferenceKeys.SUBS_CONTINUE_WATCHING_ENABLED, preferences, onToggle)
    // Mod.18: bulk mark-as-watched, snooze, pins, duration filter,
    // new-video notifications, oldest-first sort, play all unwatched.
    SettingsToggle(stringResource(R.string.settings_subs_mark_watched), stringResource(R.string.settings_subs_mark_watched_summary),
        PreferenceKeys.SUBS_MARK_WATCHED_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_snooze), stringResource(R.string.settings_subs_snooze_summary),
        PreferenceKeys.SUBS_SNOOZE_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_pin_channels), stringResource(R.string.settings_subs_pin_channels_summary),
        PreferenceKeys.SUBS_PIN_CHANNELS_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_duration_filter), stringResource(R.string.settings_subs_duration_filter_summary),
        PreferenceKeys.SUBS_DURATION_FILTER_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_new_video_notify), stringResource(R.string.settings_subs_new_video_notify_summary),
        PreferenceKeys.SUBS_NEW_VIDEO_NOTIFY_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_oldest_first), stringResource(R.string.settings_subs_oldest_first_summary),
        PreferenceKeys.SUBS_OLDEST_FIRST_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_play_all), stringResource(R.string.settings_subs_play_all_summary),
        PreferenceKeys.SUBS_PLAY_ALL_ENABLED, preferences, onToggle)
    // Video blocker (mod.20 item 9) + scheduled auto backup (mod.20
    // item 11, in the Subscriptions group: it backs up the
    // subscriptions state, lists and history).
    SettingsToggle(stringResource(R.string.settings_subs_blocker), stringResource(R.string.settings_subs_blocker_summary),
        PreferenceKeys.SUBS_BLOCKER_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_subs_auto_backup), stringResource(R.string.settings_subs_auto_backup_summary),
        PreferenceKeys.SUBS_AUTO_BACKUP_ENABLED, preferences, onToggle)
    // Hidden videos (mod.20 item 3) and blocker rules (mod.20 item 9):
    // the sections keep their own state and refresh themselves; there
    // is no feed state in Settings to re-read, so onChanged is a no-op.
    val context = LocalContext.current
    val hiddenVideosStore = remember { HiddenVideosStore(context) }
    val blockerStore = remember { SubsBlockerStore(context) }
    SubsBlockerSettingsSection(blockerStore, onChanged = {})
    SubsHiddenVideosSection(hiddenVideosStore, onChanged = {})
}

/**
 * App language choice (mod.12): Arabic (the default — seeded on first
 * launch) or English. Only these two; General settings offers the same
 * three choices (System default, English, العربية) since mod.13.
 * Writes through the same AppLocale path, so the whole UI switches.
 */
@Composable
private fun ModLanguageRow(onSelectLanguage: (String) -> Unit) {
    val context = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    val current = AppLocale.tag(context)
    val label = when (current) {
        "ar" -> "العربية"
        "en" -> "English"
        "" -> stringResource(R.string.settings_language_system)
        else -> java.util.Locale.forLanguageTag(current).displayName
    }
    SettingsRow(stringResource(R.string.settings_language), value = label,
        tag = "settings-row-mod-language", onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(R.string.settings_language),
        options = listOf("العربية" to (current == "ar"), "English" to (current == "en")),
        tag = "mod-language-dialog",
        onSelect = { index ->
            onSelectLanguage(if (index == 0) "ar" else "en"); dialog = false
        },
        onDismiss = { dialog = false })
}

@Composable
private fun PlaybackSettings(preferences: Map<String, Boolean>, onToggle: (String, Boolean) -> Unit) {
    SettingsGroup(stringResource(R.string.settings_playback))
    SettingsToggle(stringResource(R.string.settings_background_play), stringResource(R.string.settings_background_play_summary),
        PreferenceKeys.ENABLE_BACKGROUND_PLAY, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_pip), stringResource(R.string.settings_pip_summary),
        PreferenceKeys.ENABLE_PIP, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_remember_position), stringResource(R.string.settings_remember_position_summary),
        PreferenceKeys.REMEMBER_LAST_POSITION, preferences, onToggle)
}

@Composable
private fun NotificationSettings(notificationsEnabled: Boolean, onOpen: () -> Unit) {
    SettingsGroup(stringResource(R.string.settings_group_system))
    SettingsRow(stringResource(R.string.settings_notifications),
        value = stringResource(if (notificationsEnabled) R.string.settings_notifications_state_on
        else R.string.settings_notifications_state_off),
        tag = "settings-notifications-state")
    SettingsRow(stringResource(R.string.settings_open_system_settings), stringResource(R.string.settings_open_system_settings_summary),
        tag = "settings-open-notification-settings", onClick = onOpen)
}

@Composable
private fun SubsWindowDaysRow() {
    val manager = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>() }
    var days by remember(manager) { mutableStateOf(manager?.subsWindowDays() ?: 7) }
    var dialog by remember { mutableStateOf(false) }
    var customDialog by remember { mutableStateOf(false) }
    if (manager == null) return
    // Custom window (mod.4): any number of days, not just 0/3/7/14/30.
    // The stored value is still just SUBS_WINDOW_DAYS (0..90) — a custom
    // value is a plain number in that range, so it persists and applies
    // exactly like the preset ones.
    val standardDays = listOf(0, 3, 7, 14, 30)
    SettingsRow(stringResource(R.string.settings_subs_window_days),
        stringResource(R.string.settings_subs_window_days_summary),
        value = if (days == 0) stringResource(R.string.subs_window_all_time) else pluralStringResource(R.plurals.subs_window_days, days, days), tag = "settings-row-subs-window-days", onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(R.string.settings_subs_window_days),
        options = standardDays.map { it to (it == days) }.map { (d, sel) -> (if (d == 0) stringResource(R.string.subs_window_all_time) else pluralStringResource(R.plurals.subs_window_days, d, d)) to sel } +
            listOf(stringResource(R.string.subs_window_custom) to (days !in standardDays)),
        tag = "subs-window-days-dialog",
        onSelect = { index ->
            dialog = false
            if (index == standardDays.size) customDialog = true
            else {
                val next = standardDays[index]
                manager.setSubsWindowDays(next); days = next
            }
        },
        onDismiss = { dialog = false })
    if (customDialog) CustomWindowDaysDialog(
        initialDays = days,
        onConfirm = { next -> manager.setSubsWindowDays(next); days = next; customDialog = false },
        onDismiss = { customDialog = false })
}

/**
 * Custom window dialog (mod.4): enter an exact number of days (1–90).
 * Shared by the Settings window-length row and the Subscriptions chip
 * row — one dialog, both call sites.
 */
@Composable
internal fun CustomWindowDaysDialog(initialDays: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    val standardDays = listOf(0, 3, 7, 14, 30)
    var text by remember { mutableStateOf(if (initialDays !in standardDays) "$initialDays" else "") }
    val parsed = text.toIntOrNull()
    val valid = parsed != null && parsed in 1..90
    com.hhst.youtubelite.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(R.string.subs_window_custom_title), size = 16, line = 22, weight = FontWeight.Medium) },
        text = {
            Column {
                AppText(stringResource(R.string.subs_window_custom_hint), size = 14, line = 20, color = DesignTokens.Secondary)
                Spacer(Modifier.height(12.dp))
                BasicTextField(text, { next -> text = next.filter { it.isDigit() }.take(2) },
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(DesignTokens.Surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp).testTag("subs-window-custom-input"),
                    textStyle = DesignTokens.text(16, 22), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(parsed!!) }),
                    decorationBox = { field ->
                        Box(Modifier.fillMaxWidth()) {
                            if (text.isEmpty()) AppText("7", size = 16, line = 22, color = DesignTokens.Secondary)
                            field()
                        }
                    })
            }
        },
        confirmButton = {
            com.hhst.youtubelite.ui.components.AppTextButton(onClick = { if (valid) onConfirm(parsed!!) }, enabled = valid) {
                AppText(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            com.hhst.youtubelite.ui.components.AppTextButton(onClick = onDismiss) {
                AppText(stringResource(R.string.cancel))
            }
        })
}

/**
 * The channel checklist order (mod.27): the saved order first (ids that are
 * no longer subscribed are ignored), then every other channel by name - so a
 * new subscription appears at the end until it is dragged somewhere else.
 */
private fun orderedChannelRows(
    directory: List<Pair<String, String>>,
    order: List<String>,
): List<Pair<String, String>> {
    if (order.isEmpty()) return directory.sortedBy { it.second.ifBlank { it.first } }
    val byId = directory.associateBy { it.first }
    val ordered = order.mapNotNull { byId[it] }
    val rest = directory.filter { it.first !in order }.sortedBy { it.second.ifBlank { it.first } }
    return ordered + rest
}

/**
 * All-channels checklist (mod.3, replaces the mod.2 "Hidden channels"
 * list that only showed already-hidden channels): every subscribed
 * channel from the directory, each with a checkbox. Checked = the
 * channel shows in Subscriptions; unchecked = all three of its sections
 * are hidden. A channel with only some sections hidden (via the feed's
 * Hide button) still shows as checked, with a "Some sections hidden"
 * note. Names come from the directory the Subscriptions screen keeps
 * up to date; a channel whose name was never recorded falls back to
 * its id.
 *
 * Visual feedback (mod.4 fix): the tap writes through to the manager
 * (that persists it — the uncheck always worked), but the Settings
 * activity only recomposes when its preferences map changes, and a
 * hide-flag change does not alter that map (the flags are not in
 * PreferenceKeys.DEFAULTS, and the map comparison is structural), so
 * the checkbox used to look dead until the user left and re-entered
 * Settings. The row now keeps its own per-channel hidden counts and
 * updates them in the tap handler, so the checkbox shows the new state
 * at once.
 */
/**
 * The slot a dragged row would land in (mod.29): walk from [from] towards the
 * drag direction, spending one row height per step, and stop once the finger
 * has not passed the middle of the next row. Pure index math against the
 * measured row heights, so the visible list never reorders mid-gesture.
 */
private fun dragTargetSlot(
    rows: List<Pair<String, String>>,
    from: Int,
    offsetY: Float,
    heightOf: (String) -> Float,
): Int {
    if (from < 0 || from > rows.lastIndex) return from
    var index = from
    var remaining = offsetY
    if (remaining > 0f) {
        while (index < rows.lastIndex) {
            val step = heightOf(rows[index + 1].first)
            if (step <= 0f || remaining <= step / 2f) break
            remaining -= step
            index += 1
        }
    } else if (remaining < 0f) {
        while (index > 0) {
            val step = heightOf(rows[index - 1].first)
            if (step <= 0f || -remaining <= step / 2f) break
            remaining += step
            index -= 1
        }
    }
    return index
}

/** The line that shows where the dragged channel will land (mod.29). */
@Composable
private fun ChannelDropIndicator() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(2.dp)
        .clip(RoundedCornerShape(1.dp)).background(DesignTokens.Link))
}

@Composable
private fun SubsChannelsChecklistSection() {
    val manager = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>() }
    if (manager == null) return
    val directory = manager.subsChannelDirectory()
    val hiddenCounts = remember { mutableStateMapOf<String, Int>() }
    // Channel groups (mod.17): per-channel assignment, kept locally like
    // the hidden counts above — the Settings activity only recomposes
    // when its preferences map changes, and group assignments are not in
    // PreferenceKeys.DEFAULTS, so the tap handler owns the visible state.
    val groupOfState = remember { mutableStateMapOf<String, String>() }
    var groups by remember { mutableStateOf(manager.subsChannelGroups()) }
    var manageGroupsDialog by remember { mutableStateOf(false) }
    var assignChannelId by remember { mutableStateOf<String?>(null) }
    // Mod.27: channel order + logos in this list. The order is the same one
    // the Subscriptions avatar strip uses (ExtensionManager.subsChannelOrder),
    // so a drag here is saved and applied to the strip and the feed at once.
    // `rows` is the visible, draggable list.
    var order by remember { mutableStateOf(manager.subsChannelOrder()) }
    val rows = remember { mutableStateListOf<Pair<String, String>>().apply {
        addAll(orderedChannelRows(directory, manager.subsChannelOrder()))
    } }
    LaunchedEffect(directory, order) {
        val next = orderedChannelRows(directory, order)
        if (rows != next) { rows.clear(); rows.addAll(next) }
    }
    val rowHeights = remember { mutableStateMapOf<String, Int>() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    // Mod.29: the slot the dragged row started in and the slot it would land
    // in. The list itself is NOT reordered while the finger is down — doing
    // that recomposed the row sequence under the pointer, restarted the
    // gesture's pointerInput and dropped the drag after one step.
    var dragStartIndex by remember { mutableStateOf(-1) }
    var dragTargetIndex by remember { mutableStateOf(-1) }
    // Where the insertion line is drawn: the slot boundary the row will move to.
    val dropIndicator = when {
        draggingId == null || dragStartIndex < 0 || dragTargetIndex < 0 -> -1
        dragTargetIndex > dragStartIndex -> dragTargetIndex + 1
        dragTargetIndex < dragStartIndex -> dragTargetIndex
        else -> -1
    }
    SettingsGroup(stringResource(R.string.subs_channels))
    // Manage groups (mod.17): create / rename / delete channel groups.
    SettingsRow(stringResource(R.string.subs_channel_groups_manage),
        stringResource(R.string.subs_channel_groups_manage_summary),
        value = pluralStringResource(R.plurals.subs_group_count, groups.size, groups.size),
        tag = "settings-row-channel-groups", onClick = { manageGroupsDialog = true })
    if (rows.isNotEmpty()) {
        AppText(stringResource(R.string.settings_subs_channels_drag_hint),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            size = 12, line = 18, color = DesignTokens.Secondary)
        // Mod.31, mod.32: how many subscribed channels already have their logo
        // saved on the phone, out of all of them, so "some logos are missing"
        // is something he can check himself - and the number goes up on its
        // own as the pass fills the gaps.
        val logoRecord = remember(directory) { manager.subsChannelLogoUrls() }
        val logosSaved = remember(directory, logoRecord) {
            directory.count { (id, _) ->
                logoRecord[id]?.let { com.hhst.youtubelite.core.YoutubeThumbnail.hasLogo(it) } == true
            }
        }
        AppText(stringResource(R.string.settings_subs_channels_logos_saved, logosSaved, directory.size),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            size = 12, line = 18, color = DesignTokens.Secondary)
    }
    if (rows.isEmpty()) {
        SettingsRow(stringResource(R.string.subs_no_channels_loaded), tag = "settings-row-channels-empty")
    } else {
        rows.forEachIndexed { index, row ->
            if (index == dropIndicator) ChannelDropIndicator()
            val channelId = row.first
            val name = row.second
            // Initialised from the persisted flags the first time this
            // channel is composed; after that the tap handler owns it.
            val hiddenCount = hiddenCounts.getOrPut(channelId) {
                listOf("videos", "shorts", "playlists").count { manager.isSubsSectionHidden(channelId, it) }
            }
            val shown = hiddenCount < 3
            val summary = when {
                hiddenCount == 3 -> stringResource(R.string.subs_hidden)
                hiddenCount > 0 -> stringResource(R.string.subs_partially_hidden)
                else -> null
            }
            // The channel's group, initialised the same way as the hidden
            // count above; the picker below owns it after the first tap.
            // (Resolved here, not inside ifBlank's lambda.)
            val group = groupOfState.getOrPut(channelId) { manager.subsGroupOf(channelId) }
            val noGroupLabel = stringResource(R.string.subs_group_none)
            // Mod.27: the channel's logo, from the name-keyed avatar map the
            // Subscriptions screen records; the bytes come from the pinned
            // store, so the logo still renders offline.
            val dragging = draggingId == channelId
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .zIndex(if (dragging) 1f else 0f)
                .graphicsLayer {
                    translationY = if (dragging) dragOffsetY else 0f
                    alpha = if (dragging) 0.92f else 1f
                }
                .onSizeChanged { rowHeights[channelId] = it.height }
                .toggleable(value = shown, role = Role.Checkbox) { checked ->
                    for (section in listOf("videos", "shorts", "playlists")) {
                        manager.setSubsSectionHidden(channelId, section, !checked)
                    }
                    hiddenCounts[channelId] = if (checked) 0 else 3
                }
                // Mod.27, fixed in mod.29: press and hold a row, then drag it
                // up or down to put the channels in your own order. The row
                // follows the finger for the whole gesture and the list is
                // reordered once, when the finger lifts; the saved order is the
                // same one the Subscriptions strip follows.
                .pointerInput(channelId) {
                    val fallbackRowHeight = 56.dp.toPx()
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            val start = rows.indexOfFirst { it.first == channelId }
                            draggingId = channelId
                            dragOffsetY = 0f
                            dragStartIndex = start
                            dragTargetIndex = start
                        },
                        onDragCancel = {
                            draggingId = null
                            dragOffsetY = 0f
                            dragStartIndex = -1
                            dragTargetIndex = -1
                        },
                        onDragEnd = {
                            val from = dragStartIndex
                            val to = dragTargetIndex
                            draggingId = null
                            dragOffsetY = 0f
                            dragStartIndex = -1
                            dragTargetIndex = -1
                            if (from in rows.indices && to in rows.indices && from != to) {
                                rows.add(to, rows.removeAt(from))
                                manager.setSubsChannelOrder(rows.map { it.first })
                                order = manager.subsChannelOrder()
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragOffsetY += dragAmount.y
                            val from = dragStartIndex
                            if (from >= 0) {
                                dragTargetIndex = dragTargetSlot(
                                    rows = rows,
                                    from = from,
                                    offsetY = dragOffsetY,
                                    heightOf = { id ->
                                        rowHeights[id]?.takeIf { it > 0 }?.toFloat() ?: fallbackRowHeight
                                    },
                                )
                            }
                        },
                    )
                }
                .testTag("settings-channel-$channelId")
                .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(DesignTokens.Surface),
                    contentAlignment = Alignment.Center) {
                    com.hhst.youtubelite.ui.YoutubeThumb(
                        url = null,
                        modifier = Modifier.fillMaxSize(),
                        placeholder = {
                            AppText(name.firstOrNull()?.uppercase().orEmpty(),
                                size = 14, line = 18, color = DesignTokens.Secondary)
                        })
                }
                Spacer(Modifier.width(8.dp))
                Checkbox(checked = shown, onCheckedChange = null)
                Spacer(Modifier.width(8.dp))
                SettingsLabels(name.ifBlank { channelId }, summary, Modifier.weight(1f))
                // Group chip (mod.17): the channel's group, or "No group".
                // A nested clickable inside the toggleable row: tapping
                // the chip opens the group picker, tapping the rest of
                // the row toggles the checkbox.
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(DesignTokens.Surface)
                    .clickable(role = Role.Button) { assignChannelId = channelId }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("settings-channel-group-$channelId"),
                    contentAlignment = Alignment.Center) {
                    AppText(group.ifBlank { noGroupLabel }, size = 12, line = 16,
                        color = if (group.isBlank()) DesignTokens.Secondary else DesignTokens.Link)
                }
            }
        }
        if (dropIndicator == rows.size) ChannelDropIndicator()
    }
    if (manageGroupsDialog) ChannelGroupsDialog(
        groups = groups,
        onAdd = { name ->
            manager.setSubsChannelGroups(groups + name)
            groups = manager.subsChannelGroups()
        },
        onRename = { old, new ->
            manager.renameSubsChannelGroup(old, new)
            groups = manager.subsChannelGroups()
            for ((id, g) in groupOfState.toMap()) if (g == old) groupOfState[id] = new
        },
        onDelete = { name ->
            manager.deleteSubsChannelGroup(name)
            groups = manager.subsChannelGroups()
            for ((id, g) in groupOfState.toMap()) if (g == name) groupOfState[id] = ""
        },
        onDismiss = { manageGroupsDialog = false })
    assignChannelId?.let { channelId ->
        RadioDialog(
            title = stringResource(R.string.subs_group_assign_title),
            options = listOf(stringResource(R.string.subs_group_none) to groupOfState[channelId].isNullOrBlank()) +
                groups.map { it to (groupOfState[channelId] == it) },
            tag = "channel-group-dialog",
            onSelect = { index ->
                val next = if (index == 0) "" else groups[index - 1]
                manager.setSubsGroupOf(channelId, next)
                groupOfState[channelId] = next
                assignChannelId = null
            },
            onDismiss = { assignChannelId = null })
    }
}

/**
 * Manage channel groups (mod.17): create a group by name, rename or
 * delete existing ones. The Add button stays disabled for a blank name,
 * a duplicate name, or the 20-group cap. Deleting a group only ungroups
 * its channels — nothing is hidden or removed.
 */
@Composable
private fun ChannelGroupsDialog(groups: List<String>, onAdd: (String) -> Unit,
    onRename: (String, String) -> Unit, onDelete: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    val trimmed = text.trim()
    val canAdd = trimmed.isNotEmpty() && trimmed !in groups && groups.size < 20
    com.hhst.youtubelite.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(R.string.subs_channel_groups_manage), size = 16, line = 22, weight = FontWeight.Medium) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(text, { next -> text = next.take(40) },
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(DesignTokens.Surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp).testTag("channel-group-name-input"),
                        textStyle = DesignTokens.text(16, 22), singleLine = true,
                        decorationBox = { field ->
                            Box(Modifier.fillMaxWidth()) {
                                if (text.isEmpty()) AppText(stringResource(R.string.subs_group_name_hint), size = 16, line = 22, color = DesignTokens.Secondary)
                                field()
                            }
                        })
                    Spacer(Modifier.width(8.dp))
                    com.hhst.youtubelite.ui.components.AppTextButton(
                        onClick = { if (canAdd) { onAdd(trimmed); text = "" } }, enabled = canAdd) {
                        AppText(stringResource(R.string.subs_group_add))
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (groups.isEmpty()) {
                    AppText(stringResource(R.string.subs_group_empty), size = 14, line = 20, color = DesignTokens.Secondary)
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        groups.forEach { group ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppText(group, Modifier.weight(1f), size = 14, line = 20, maxLines = 1)
                                com.hhst.youtubelite.ui.components.AppTextButton(onClick = { renameTarget = group }) {
                                    AppText(stringResource(R.string.subs_group_rename), color = DesignTokens.Link)
                                }
                                com.hhst.youtubelite.ui.components.AppTextButton(onClick = { onDelete(group) }) {
                                    AppText(stringResource(R.string.subs_group_delete), color = DesignTokens.Link)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            com.hhst.youtubelite.ui.components.AppTextButton(onClick = onDismiss) {
                AppText(stringResource(R.string.cancel))
            }
        })
    renameTarget?.let { target ->
        GroupNameDialog(
            titleRes = R.string.subs_group_rename_title,
            initialName = target,
            groups = groups,
            onConfirm = { next -> onRename(target, next); renameTarget = null },
            onDismiss = { renameTarget = null })
    }
}

/**
 * Rename a channel group (mod.17): a name field with confirm. The new
 * name must be non-blank and not already used by another group; keeping
 * the current name is allowed (confirm stays enabled, nothing changes).
 */
@Composable
private fun GroupNameDialog(titleRes: Int, initialName: String, groups: List<String>,
    onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initialName) }
    val trimmed = text.trim()
    val valid = trimmed.isNotEmpty() && (trimmed == initialName || trimmed !in groups)
    com.hhst.youtubelite.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(titleRes), size = 16, line = 22, weight = FontWeight.Medium) },
        text = {
            BasicTextField(text, { next -> text = next.take(40) },
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(DesignTokens.Surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp).testTag("channel-group-rename-input"),
                textStyle = DesignTokens.text(16, 22), singleLine = true,
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth()) {
                        if (text.isEmpty()) AppText(stringResource(R.string.subs_group_name_hint), size = 16, line = 22, color = DesignTokens.Secondary)
                        field()
                    }
                })
        },
        confirmButton = {
            com.hhst.youtubelite.ui.components.AppTextButton(
                onClick = { if (valid) onConfirm(trimmed) }, enabled = valid) {
                AppText(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            com.hhst.youtubelite.ui.components.AppTextButton(onClick = onDismiss) {
                AppText(stringResource(R.string.cancel))
            }
        })
}

/**
 * Header behaviour choice (Mod additions setting): Pinned keeps the
 * header fixed while scrolling; Collapsing lets it slide away as you
 * scroll and come back on scroll-down. Stored as a Long in
 * ExtensionManager (0 = Pinned, 1 = Collapsing).
 */
@Composable
private fun HeaderBehaviorRow() {
    val manager = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>() }
    if (manager == null) return
    var dialog by remember { mutableStateOf(false) }
    val collapsing = manager.subsHeaderCollapsing()
    SettingsRow(stringResource(R.string.settings_subs_header_behavior),
        stringResource(R.string.settings_subs_header_behavior_summary),
        value = stringResource(if (collapsing) R.string.settings_subs_header_collapsing else R.string.settings_subs_header_pinned),
        tag = "settings-row-subs-header-behavior", onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(R.string.settings_subs_header_behavior),
        options = listOf(
            stringResource(R.string.settings_subs_header_pinned) to !collapsing,
            stringResource(R.string.settings_subs_header_collapsing) to collapsing),
        tag = "subs-header-behavior-dialog",
        onSelect = { index ->
            manager.setSubsHeaderMode(if (index == 1) 1 else 0)
            dialog = false
        },
        onDismiss = { dialog = false })
}

/**
 * Pill-row design choice (Mod additions setting): which look the two
 * pill rows in the Subscriptions feed use — Pills, Segmented or
 * Compact. Stored as a Long in ExtensionManager (0/1/2).
 */
@Composable
private fun PillDesignRow() {
    val manager = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>() }
    if (manager == null) return
    var dialog by remember { mutableStateOf(false) }
    val design = manager.subsPillDesign()
    val options = listOf(
        R.string.settings_subs_pill_design_pills,
        R.string.settings_subs_pill_design_segmented,
        R.string.settings_subs_pill_design_compact)
    SettingsRow(stringResource(R.string.settings_subs_pill_design),
        stringResource(R.string.settings_subs_pill_design_summary),
        value = stringResource(options[design.coerceIn(0, 2)]),
        tag = "settings-row-subs-pill-design", onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(R.string.settings_subs_pill_design),
        options = options.mapIndexed { index, res -> stringResource(res) to (index == design) },
        tag = "subs-pill-design-dialog",
        onSelect = { index -> manager.setSubsPillDesign(index); dialog = false },
        onDismiss = { dialog = false })
}

/**
 * Feed layout choice (Mod additions setting): how the Subscriptions
 * feed renders videos — the current grid, a list, or large cards.
 * Stored as a Long in ExtensionManager (0/1/2).
 */
@Composable
private fun FeedLayoutRow() {
    val manager = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>() }
    if (manager == null) return
    var dialog by remember { mutableStateOf(false) }
    val layout = manager.subsFeedLayout()
    val options = listOf(
        R.string.settings_subs_feed_layout_grid,
        R.string.settings_subs_feed_layout_list,
        R.string.settings_subs_feed_layout_cards)
    SettingsRow(stringResource(R.string.settings_subs_feed_layout),
        stringResource(R.string.settings_subs_feed_layout_summary),
        value = stringResource(options[layout.coerceIn(0, 2)]),
        tag = "settings-row-subs-feed-layout", onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(R.string.settings_subs_feed_layout),
        options = options.mapIndexed { index, res -> stringResource(res) to (index == layout) },
        tag = "subs-feed-layout-dialog",
        onSelect = { index -> manager.setSubsFeedLayout(index); dialog = false },
        onDismiss = { dialog = false })
}

/**
 * Font size choice (mod.16): how big the app's text is — Small (85%),
 * Default (100%), Large (115%) or Extra large (130%). Stored as a Long
 * percent in ExtensionManager (APP_FONT_SCALE); the app theme re-reads
 * it on every resume, so it applies when coming back to any screen. The
 * Settings activity recreates itself so the new size shows at once.
 */
@Composable
private fun FontSizeRow() {
    val manager = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>() }
    if (manager == null) return
    val context = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    var scale by remember { mutableStateOf(manager.appFontScale()) }
    val options = listOf(
        85 to R.string.settings_font_size_small,
        100 to R.string.settings_font_size_default,
        115 to R.string.settings_font_size_large,
        130 to R.string.settings_font_size_extra_large)
    SettingsRow(stringResource(R.string.settings_font_size),
        stringResource(R.string.settings_font_size_summary),
        value = stringResource(options.firstOrNull { it.first == scale }?.second ?: R.string.settings_font_size_default),
        tag = "settings-row-font-size", onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(R.string.settings_font_size),
        options = options.map { (percent, res) -> stringResource(res) to (percent == scale) },
        tag = "font-size-dialog",
        onSelect = { index ->
            val next = options[index].first
            manager.setAppFontScale(next)
            scale = next
            dialog = false
            (context as? android.app.Activity)?.recreate()
        },
        onDismiss = { dialog = false })
}

/**
 * Per-channel download quality (mod.18): pick a channel, then pick a
 * quality for it (or "Use global default" to clear it). A channel with
 * its own quality downloads at that quality wherever a download starts
 * — the feed's Download-all batch, auto-download, and the nightly job;
 * every other channel uses the global default, as before. The row shows
 * how many channels have their own quality set.
 */
@Composable
private fun ChannelQualityRow() {
    val manager = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>() }
    if (manager == null) return
    val directory = manager.subsChannelDirectory()
    var pickChannel by remember { mutableStateOf(false) }
    var qualityChannel by remember { mutableStateOf<Pair<String, String>?>(null) }
    var qualityCount by remember { mutableStateOf(manager.subsChannelQualityCount()) }
    // Same list the download sheet offers (DownloadScreens.kt) and the
    // manager validates against — a value outside it is treated as unset.
    val qualities = listOf("144p", "240p", "360p", "480p", "720p", "1080p", "1440p", "2160p")
    SettingsRow(stringResource(R.string.download_quality), stringResource(R.string.settings_subs_channel_quality_summary),
        value = if (qualityCount == 0) null else stringResource(R.string.subs_channel_quality_count, qualityCount),
        tag = "settings-row-subs-channel-quality",
        onClick = if (directory.isEmpty()) null else ({ pickChannel = true }))
    if (pickChannel) RadioDialog(
        title = stringResource(R.string.subs_channel_quality_pick_channel),
        options = directory.map { (_, name) -> name to false },
        tag = "channel-quality-channel-dialog",
        onSelect = { index ->
            qualityChannel = directory[index]
            pickChannel = false
        },
        onDismiss = { pickChannel = false })
    qualityChannel?.let { (channelId, name) ->
        val current = manager.subsDownloadQualityFor(channelId)
        RadioDialog(
            title = name,
            options = listOf(stringResource(R.string.subs_channel_quality_default) to current.isEmpty()) +
                qualities.map { it to (it == current) },
            tag = "channel-quality-dialog",
            onSelect = { index ->
                manager.setSubsDownloadQualityFor(channelId, if (index == 0) null else qualities[index - 1])
                qualityCount = manager.subsChannelQualityCount()
                qualityChannel = null
            },
            onDismiss = { qualityChannel = null })
    }
}

/**
 * Auto-download network choice (mod.16): Wi-Fi only (the default) or
 * any network (mobile data allowed too). Stored as a Long in
 * ExtensionManager (SUBS_AUTO_DOWNLOAD_NETWORK, 0/1).
 */
@Composable
private fun AutoDownloadNetworkRow() {
    val manager = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.hhst.youtubelite.extension.ExtensionManager>() }
    if (manager == null) return
    var dialog by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(manager.subsAutoDownloadNetwork()) }
    val options = listOf(
        R.string.settings_subs_auto_download_wifi_only,
        R.string.settings_subs_auto_download_any_network)
    SettingsRow(stringResource(R.string.settings_subs_auto_download_network),
        stringResource(R.string.settings_subs_auto_download_network_summary),
        value = stringResource(options[mode.coerceIn(0, 1)]),
        tag = "settings-row-subs-auto-download-network", onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(R.string.settings_subs_auto_download_network),
        options = options.mapIndexed { index, res -> stringResource(res) to (index == mode) },
        tag = "subs-auto-download-network-dialog",
        onSelect = { index -> manager.setSubsAutoDownloadNetwork(index); mode = index; dialog = false },
        onDismiss = { dialog = false })
}

@Composable
internal fun RadioDialog(title: String, options: List<Pair<String, Boolean>>, tag: String,
                        onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    val haptic = com.hhst.youtubelite.ui.design.rememberHapticAction()
    com.hhst.youtubelite.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(title, size = 16, line = 22, weight = FontWeight.Medium) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag(tag)) {
                options.forEachIndexed { index, (label, selected) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { if (!selected) haptic(); onSelect(index) })
                        .testTag("$tag-option-$index").padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AppText(label, Modifier.weight(1f), size = 14, line = 20)
                        if (selected) AppIcon(AppIcon.Check, color = com.hhst.youtubelite.ui.theme.AppStyle.Action,
                            modifier = Modifier.size(18.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            com.hhst.youtubelite.ui.components.AppTextButton(onClick = onDismiss) {
                AppText(stringResource(R.string.cancel))
            }
        })
}
