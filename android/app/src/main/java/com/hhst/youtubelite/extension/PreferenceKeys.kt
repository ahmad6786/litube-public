package com.hhst.youtubelite.extension

/** Preference keys and first-launch defaults. Strings keep the historical key layout. */
object PreferenceKeys {
    const val HAPTIC_STRENGTH = "haptic_strength"
    const val THEME_MODE = "theme_mode"
    const val APP_LANGUAGE = "app_language"
    const val ENABLE_DISPLAY_DISLIKES = "enable_display_dislikes"
    const val ENABLE_HIDE_SHORTS = "enable_hide_shorts"
    const val PRIVATE_BROWSING = "private_browsing"
    const val REMEMBER_QUALITY = "remember_quality"
    const val REMEMBER_PLAYBACK_SPEED = "remember_playback_speed"
    const val REMEMBER_LAST_POSITION = "remember_last_position"
    const val REMEMBER_RESIZE_MODE = "remember_resize_mode"
    const val USE_ORIGINAL_TITLE = "use_original_title"

    const val ENABLE_AUTOPLAY = "enable_autoplay"
    const val ENABLE_BACKGROUND_PLAY = "enable_background_play"
    const val ENABLE_PIP = "enable_pip"
    const val ENABLE_IN_APP_MINI_PLAYER = "enable_in_app_mini_player"
    const val DATA_SAVER = "data_saver"

    const val SKIP_SPONSORS = "skip_sponsors"
    const val SKIP_SELF_PROMO = "skip_self_promo"
    const val SKIP_INTERACTION = "skip_interaction"
    const val SKIP_INTRO = "skip_intro"
    const val SKIP_OUTRO = "skip_outro"
    const val SKIP_PREVIEW = "skip_preview"
    const val SKIP_MUSIC_OFFTOPIC = "skip_music_offtopic"
    const val SKIP_FILLER = "skip_filler"
    const val SKIP_POI_HIGHLIGHT = "skip_poi_highlight"
    const val SPONSOR_COUNTDOWN = "sponsor_countdown"

    const val DEARROW_TITLES = "dearrow_titles"
    const val DEARROW_THUMBNAILS = "dearrow_thumbnails"

    const val ENABLE_SHOW_LIKES = "enable_show_likes"

    // --- LiTube additions (Ahmad): one toggle per addition, all additive ---
    const val SUBS_SECTIONS_ENABLED = "subs_sections_enabled"
    const val SUBS_WINDOW_ENABLED = "subs_window_enabled"
    const val SUBS_WATCHED_ENABLED = "subs_watched_enabled"
    const val SUBS_REFRESH_ON_OPEN_ENABLED = "subs_refresh_on_open_enabled"
    /** Last-N-days window in days; stored as a Long, not a boolean toggle. Default 7; 0 = All time. */
    const val SUBS_WINDOW_DAYS = "subs_window_days"
    /** Header behaviour in Subscriptions; stored as a Long, not a boolean toggle. 0 = Pinned (default), 1 = Collapsing. */
    const val SUBS_HEADER_MODE = "subs_header_mode"
    /** Pill-row design in Subscriptions; stored as a Long. 0 = Pills (default), 1 = Segmented, 2 = Compact. */
    const val SUBS_PILL_DESIGN = "subs_pill_design"
    /** Subscriptions feed layout; stored as a Long. 0 = Current grid (default), 1 = List, 2 = Large cards. */
    const val SUBS_FEED_LAYOUT = "subs_feed_layout"
    /** Hide watched videos in Subscriptions; boolean toggle, default off. */
    const val SUBS_HIDE_WATCHED_ENABLED = "subs_hide_watched_enabled"
    /** "Load all" button at the top of Subscriptions; boolean toggle, default on. */
    const val SUBS_LOAD_ALL_ENABLED = "subs_load_all_enabled"
    /** Load the whole selected window automatically on open/refresh instead of
     *  waiting for "Load more"; boolean toggle, default off (it uses data). */
    const val SUBS_AUTO_LOAD_WINDOW = "subs_auto_load_window"
    /** Group downloaded videos by channel / playlist / series in Downloads; boolean toggle, default on. */
    const val SUBS_DOWNLOADS_GROUPED_ENABLED = "subs_downloads_grouped_enabled"
    /** mod.59: automatic channel-logo download for Downloads; boolean toggle, default on. Manual long-press and the save button ignore it. */
    const val DOWNLOADS_AUTO_LOGOS_ENABLED = "downloads_auto_logos_enabled"
    /** mod.59: automatic video-thumbnail download for Downloads; boolean toggle, default on. The save button ignores it. */
    const val DOWNLOADS_AUTO_THUMBS_ENABLED = "downloads_auto_thumbs_enabled"
    /** mod.62 suggestion 6: sort downloads several ways; boolean toggle, default on
     *  (the default order stays the real publish date, so nothing moves). */
    const val DOWNLOADS_SORT_ENABLED = "downloads_sort_enabled"
    /** mod.62 suggestion 9: deleted downloads go to a trash bin first; boolean
     *  toggle, default OFF so deleting stays instant until Ahmad turns it on. */
    const val DOWNLOADS_TRASH_ENABLED = "downloads_trash_enabled"
    /** mod.62 suggestion 10: schedule a download for a chosen time; boolean toggle, default on. */
    const val DOWNLOADS_SCHEDULE_ENABLED = "downloads_schedule_enabled"
    /** mod.62 suggestion 33: local playlists of downloads; boolean toggle, default on. */
    const val DOWNLOADS_PLAYLISTS_ENABLED = "downloads_playlists_enabled"
    /** mod.62 suggestion 34: rename a download (display name) and note; boolean toggle, default on. */
    const val DOWNLOADS_RENAME_ENABLED = "downloads_rename_enabled"
    /** mod.62 suggestion 35: share the downloaded file; boolean toggle, default on. */
    const val DOWNLOADS_SHARE_ENABLED = "downloads_share_enabled"
    /** Drag the channel avatars in the strip to reorder them; boolean toggle, default on. */
    const val SUBS_CHANNEL_REORDER_ENABLED = "subs_channel_reorder_enabled"
    /** Subscriptions feed as one list across all channels sorted by publish
     *  date (like YouTube) instead of grouped per channel; boolean toggle,
     *  default on. */
    const val SUBS_CHRONOLOGICAL_FEED = "subs_chronological_feed"
    /** Auto-download new videos from channels Ahmad chooses; boolean toggle, default off. */
    const val SUBS_AUTO_DOWNLOAD_ENABLED = "subs_auto_download_enabled"
    /** Show the watch-progress bar on video thumbnails; boolean toggle, default on. */
    const val SUBS_PROGRESS_ENABLED = "subs_progress_enabled"
    /** Show the unwatched-videos count for the current window; boolean toggle, default on. */
    const val SUBS_UNWATCHED_COUNT_ENABLED = "subs_unwatched_count_enabled"
    /** App-wide font size as a percent (85/100/115/130); stored as a Long, default 100. */
    const val APP_FONT_SCALE = "app_font_scale"
    /** Auto-download network mode; stored as a Long. 0 = Wi-Fi only (default), 1 = any network. */
    const val SUBS_AUTO_DOWNLOAD_NETWORK = "subs_auto_download_network"
    /** Channel groups in Subscriptions; boolean toggle, default on. */
    const val SUBS_GROUPS_ENABLED = "subs_groups_enabled"
    /** Nightly auto-download (WorkManager, Wi-Fi + charging); boolean toggle, default off. */
    const val SUBS_NIGHTLY_DOWNLOAD_ENABLED = "subs_nightly_download_enabled"
    /** Mark many videos as watched at once (all visible / date range / multi-select); boolean toggle, default on. */
    const val SUBS_MARK_WATCHED_ENABLED = "subs_mark_watched_enabled"
    /** Snooze a channel for 7 or 30 days; boolean toggle, default on. */
    const val SUBS_SNOOZE_ENABLED = "subs_snooze_enabled"
    /** Pin channels so they stay first in the avatar strip; boolean toggle, default on. */
    const val SUBS_PIN_CHANNELS_ENABLED = "subs_pin_channels_enabled"
    /** Filter the feed by video length (short / medium / long); boolean toggle, default on. */
    const val SUBS_DURATION_FILTER_ENABLED = "subs_duration_filter_enabled"
    /** Download quality per channel (falls back to the global default); boolean toggle, default on. */
    const val SUBS_CHANNEL_QUALITY_ENABLED = "subs_channel_quality_enabled"
    /** New-video notifications for chosen channels; boolean toggle, default off. */
    const val SUBS_NEW_VIDEO_NOTIFY_ENABLED = "subs_new_video_notify_enabled"
    /** Oldest-first sort option in Subscriptions; boolean toggle, default on (default order stays newest-first). */
    const val SUBS_OLDEST_FIRST_ENABLED = "subs_oldest_first_enabled"
    /** Play all unwatched videos of a channel, one after another; boolean toggle, default on. */
    const val SUBS_PLAY_ALL_ENABLED = "subs_play_all_enabled"
    /** Periodic background refresh of the Subscriptions feed (WorkManager, Wi-Fi); boolean toggle, default off. */
    const val SUBS_PERIODIC_REFRESH_ENABLED = "subs_periodic_refresh_enabled"
    /** "Continue watching" row at the top of Subscriptions (started but unfinished videos); boolean toggle, default on. */
    const val SUBS_CONTINUE_WATCHING_ENABLED = "subs_continue_watching_enabled"
    /** Block channels / videos by keyword, language or low views; boolean toggle, default on. */
    const val SUBS_BLOCKER_ENABLED = "subs_blocker_enabled"
    /** Auto-download videos of followed playlists (opt-in); boolean toggle, default off. */
    const val SUBS_FOLLOWED_PLAYLIST_AUTODOWNLOAD_ENABLED = "subs_followed_playlist_autodownload_enabled"
    /** Automatic scheduled backup of subscriptions, lists and history; boolean toggle, default off. */
    const val SUBS_AUTO_BACKUP_ENABLED = "subs_auto_backup_enabled"

    // --- Atlas order #2 additions (features 10/11/14/15/16/17/18/27) ---
    /** Searchable transcript in the player More sheet; boolean toggle, default on. */
    const val TRANSCRIPT_ENABLED = "transcript_enabled"
    /** Transcript network policy; Long. 0 = Wi-Fi only, 1 = Wi-Fi + mobile data (default), 2 = never. */
    const val TRANSCRIPT_NETWORK = "transcript_network"
    /** Thumbnail preview above the seek bar while scrubbing; boolean toggle, default on. */
    const val SEEK_PREVIEW_ENABLED = "seek_preview_enabled"
    /** Separate default playback quality for Wi-Fi vs mobile data; boolean toggle, default off. */
    const val QUALITY_SPLIT_ENABLED = "quality_split_enabled"
    /** Preferred video codec (AV1/VP9/H.264); boolean toggle, default off (Auto). */
    const val CODEC_PREF_ENABLED = "codec_pref_enabled"
    /** Preferred codec; Long. 0 = AV1, 1 = VP9, 2 = H.264. */
    const val CODEC_PREF = "codec_pref"
    /** Avoid HDR renditions when an SDR one exists at the same height; boolean toggle, default off. */
    const val DISABLE_HDR_ENABLED = "disable_hdr_enabled"
    /** App design; Long. 0 = current (default), 1 = glass. */
    const val APP_DESIGN = "app_design"
    /** Pure-black AMOLED surfaces in dark mode; boolean toggle, default off. */
    const val AMOLED_ENABLED = "amoled_enabled"
    /** Accent colour index; Long. 0 = app default. */
    const val ACCENT_COLOR = "accent_color"
    /** Auto-download new videos on app open; boolean toggle, default OFF (opt-in). */
    const val APP_OPEN_AUTODOWNLOAD_ENABLED = "app_open_autodownload_enabled"
    /** App-open auto-download network policy; Long. 0 = Wi-Fi only (default), 1 = Wi-Fi + data, 2 = never. */
    const val APP_OPEN_AUTODOWNLOAD_NETWORK = "app_open_autodownload_network"
    /** Search + sort inside watch history; boolean toggle, default on. */
    const val HISTORY_SEARCH_ENABLED = "history_search_enabled"

    // --- mod.63 second approved batch (suggestions 16, 17, 21, 22, 43) ---
    /** Suggestion 16: save a clean picture of the current frame; boolean
     *  toggle, default on (the button starts in the More sheet, so the
     *  player chrome itself does not change). */
    const val PLAYER_SNAPSHOT_ENABLED = "player_snapshot_enabled"
    /** Suggestion 16 save place; Long. 0 = gallery Pictures/LiTube (default), 1 = app files only. */
    const val PLAYER_SNAPSHOT_LOCATION = "player_snapshot_location"
    /** Suggestion 17: advance/delay subtitles to fix their sync; boolean toggle, default on. */
    const val PLAYER_SUBTITLE_OFFSET_ENABLED = "player_subtitle_offset_enabled"
    /** Suggestion 21: frame-by-frame stepping while paused; boolean toggle, default on. */
    const val PLAYER_FRAME_STEP_ENABLED = "player_frame_step_enabled"
    /** Suggestion 22: ambient glow around the player in the video's colours;
     *  boolean toggle, default OFF until Ahmad turns it on. */
    const val PLAYER_AMBIENT_GLOW_ENABLED = "player_ambient_glow_enabled"
    /** Suggestion 22 glow strength; Long. 0 = soft, 1 = medium (default), 2 = strong. */
    const val PLAYER_AMBIENT_GLOW_STRENGTH = "player_ambient_glow_strength"
    /** Suggestion 43: hide/reorder the top-bar player buttons; boolean
     *  toggle, default on (the stored layout starts as the original). */
    const val PLAYER_BUTTON_LAYOUT_ENABLED = "player_button_layout_enabled"
    /** Suggestion 43 stored layout string; see PlayerButtonLayout. */
    const val PLAYER_BUTTON_LAYOUT = "player_button_layout"

    // --- mod.64 third approved batch (suggestions 36, 37, 38, 39, 40) ---
    /** Suggestion 36: scheduled backup into a folder the user picks
     *  outside the app (SAF); boolean toggle, default OFF until a
     *  folder is chosen and Ahmad turns it on. The older Downloads
     *  auto backup above is untouched. */
    const val BACKUP_EXTERNAL_ENABLED = "backup_external_enabled"
    /** Suggestion 36 period; Long index. 0 = daily (default), 1 = every 3 days, 2 = weekly. */
    const val BACKUP_EXTERNAL_PERIOD = "backup_external_period"
    /** Suggestion 36 copies kept in the chosen folder; Long count, default 3. */
    const val BACKUP_EXTERNAL_KEEP = "backup_external_keep"
    /** Suggestion 36 chosen folder (SAF tree uri string); "" = none chosen yet. */
    const val BACKUP_EXTERNAL_FOLDER = "backup_external_folder"
    /** Suggestion 37: preview a backup before restoring it (date,
     *  counts, what changes, partial restore, snapshot of the current
     *  state first); boolean toggle, default on. Off = the old plain
     *  confirm dialog. */
    const val BACKUP_PREVIEW_ENABLED = "backup_preview_enabled"
    /** Suggestion 38: import subscriptions from an OPML file;
     *  boolean toggle, default on (the row only acts when tapped). */
    const val OPML_IMPORT_ENABLED = "opml_import_enabled"
    /** Suggestion 39: home-screen widget (continue watching + new
     *  count); boolean toggle, default on — nothing runs until the
     *  widget is actually placed on the home screen. */
    const val HOME_WIDGET_ENABLED = "home_widget_enabled"
    /** Suggestion 39 widget refresh network policy, its own setting;
     *  Long. 0 = manual only (default), 1 = Wi-Fi only, 2 = any network. */
    const val HOME_WIDGET_NETWORK = "home_widget_network"
    /** Suggestion 40: long-press shortcuts on the app icon; boolean
     *  toggle, default on. Turning it off removes them all. */
    const val APP_SHORTCUTS_ENABLED = "app_shortcuts_enabled"
    /** Suggestion 40 which shortcuts show; comma list, see AppShortcuts. */
    const val APP_SHORTCUTS_SELECTION = "app_shortcuts_selection"

    // --- mod.65 fourth (last) approved batch (suggestions 42, 46, 47, 50) ---
    /** Suggestion 42: swipe actions on video cards; boolean toggle,
     *  default OFF so scrolling behaves exactly as before until Ahmad
     *  turns it on and picks an action per direction. */
    const val CARD_SWIPE_ENABLED = "card_swipe_enabled"
    /** Suggestion 42 action for a swipe to the right; Long index into
     *  SwipeCardAction. 0 = none (default), 1 = hide, 2 = watched,
     *  3 = watch later, 4 = download. */
    const val CARD_SWIPE_RIGHT = "card_swipe_right"
    /** Suggestion 42 action for a swipe to the left; same index. */
    const val CARD_SWIPE_LEFT = "card_swipe_left"
    /** mod.70: Home swipe is independent of Subscriptions swipe:
     *  its own toggle (default OFF) and its own action per direction,
     *  same SwipeCardAction index as above. */
    const val HOME_CARD_SWIPE_ENABLED = "home_card_swipe_enabled"
    const val HOME_CARD_SWIPE_RIGHT = "home_card_swipe_right"
    const val HOME_CARD_SWIPE_LEFT = "home_card_swipe_left"
    /** mod.71: swipe action 5 = save to a playlist. The left swipe
     *  defaults to it (into the fresh «التحميل لاحقًا» playlist)
     *  instead of Watch Later; a stored Watch-Later left choice is
     *  moved once, any other stored choice stays. Per-slot playlist
     *  targets and the download-later id/title are plain strings in
     *  ExtensionManager (swipe_playlist_<slot>, download_later_*),
     *  deliberately not boolean toggles here. */
    /** Suggestion 46: app lock with a PIN; boolean toggle, default OFF.
     *  Turning it on requires setting a PIN first (only a salted hash
     *  is stored, never the PIN itself). */
    const val APP_LOCK_ENABLED = "app_lock_enabled"
    /** Suggestion 46: also allow the phone's own lock (fingerprint /
     *  face / device PIN) as an alternative; boolean, default on. */
    const val APP_LOCK_BIOMETRIC = "app_lock_biometric"
    /** Suggestion 46 re-lock after leaving the app; Long index.
     *  0 = only on a fresh open (default), 1 = 1 minute away,
     *  2 = 5 minutes, 3 = 15 minutes, 4 = 30 minutes. */
    const val APP_LOCK_IDLE = "app_lock_idle"
    /** Suggestion 47: start screen; Long index. 0 = Home (default,
     *  exactly as before), 1 = Subscriptions, 2 = Downloads,
     *  3 = Library (You), 4 = last screen used. */
    const val START_SCREEN = "start_screen"
    /** Suggestion 50: manual Wi-Fi sync with the computer / another
     *  phone; boolean toggle, default OFF. Nothing listens on any
     *  port until Ahmad starts a sync by hand. */
    const val LAN_SYNC_ENABLED = "lan_sync_enabled"

    /** Legacy master switch; only used to seed [GESTURE_KEYS]. */
    const val ENABLE_PLAYER_GESTURES = "enable_player_gestures"

    const val GESTURE_TAP_WINDOWED = "gesture_tap_windowed"
    const val GESTURE_TAP_FULLSCREEN = "gesture_tap_fullscreen"
    const val GESTURE_DOUBLE_TAP_WINDOWED = "gesture_double_tap_windowed"
    const val GESTURE_DOUBLE_TAP_FULLSCREEN = "gesture_double_tap_fullscreen"
    const val GESTURE_LONG_PRESS_WINDOWED = "gesture_long_press_windowed"
    const val GESTURE_LONG_PRESS_FULLSCREEN = "gesture_long_press_fullscreen"
    const val GESTURE_BRIGHTNESS_WINDOWED = "gesture_brightness_windowed"
    const val GESTURE_BRIGHTNESS_FULLSCREEN = "gesture_brightness_fullscreen"
    const val GESTURE_VOLUME_WINDOWED = "gesture_volume_windowed"
    const val GESTURE_VOLUME_FULLSCREEN = "gesture_volume_fullscreen"
    const val GESTURE_SEEK_WINDOWED = "gesture_seek_windowed"
    const val GESTURE_SEEK_FULLSCREEN = "gesture_seek_fullscreen"
    const val GESTURE_FULLSCREEN_WINDOWED = "gesture_fullscreen_windowed"
    const val GESTURE_FULLSCREEN_FULLSCREEN = "gesture_fullscreen_fullscreen"

    val GESTURE_KEYS: List<String> = listOf(
        GESTURE_TAP_WINDOWED,
        GESTURE_TAP_FULLSCREEN,
        GESTURE_DOUBLE_TAP_WINDOWED,
        GESTURE_DOUBLE_TAP_FULLSCREEN,
        GESTURE_LONG_PRESS_WINDOWED,
        GESTURE_LONG_PRESS_FULLSCREEN,
        GESTURE_BRIGHTNESS_WINDOWED,
        GESTURE_BRIGHTNESS_FULLSCREEN,
        GESTURE_VOLUME_WINDOWED,
        GESTURE_VOLUME_FULLSCREEN,
        GESTURE_SEEK_WINDOWED,
        GESTURE_SEEK_FULLSCREEN,
        GESTURE_FULLSCREEN_WINDOWED,
        GESTURE_FULLSCREEN_FULLSCREEN,
    )

    val DEFAULTS: Map<String, Boolean> = mapOf(
        ENABLE_DISPLAY_DISLIKES to true,
        SUBS_SECTIONS_ENABLED to true,
        SUBS_WINDOW_ENABLED to true,
        SUBS_WATCHED_ENABLED to true,
        SUBS_REFRESH_ON_OPEN_ENABLED to true,
        SUBS_HIDE_WATCHED_ENABLED to false,
        SUBS_LOAD_ALL_ENABLED to true,
        SUBS_AUTO_LOAD_WINDOW to false,
        SUBS_DOWNLOADS_GROUPED_ENABLED to true,
        DOWNLOADS_AUTO_LOGOS_ENABLED to true,
        DOWNLOADS_AUTO_THUMBS_ENABLED to true,
        DOWNLOADS_SORT_ENABLED to true,
        DOWNLOADS_TRASH_ENABLED to false,
        DOWNLOADS_SCHEDULE_ENABLED to true,
        DOWNLOADS_PLAYLISTS_ENABLED to true,
        DOWNLOADS_RENAME_ENABLED to true,
        DOWNLOADS_SHARE_ENABLED to true,
        SUBS_CHANNEL_REORDER_ENABLED to true,
        SUBS_CHRONOLOGICAL_FEED to true,
        SUBS_AUTO_DOWNLOAD_ENABLED to false,
        SUBS_GROUPS_ENABLED to true,
        SUBS_NIGHTLY_DOWNLOAD_ENABLED to false,
        SUBS_MARK_WATCHED_ENABLED to true,
        SUBS_SNOOZE_ENABLED to true,
        SUBS_PIN_CHANNELS_ENABLED to true,
        SUBS_DURATION_FILTER_ENABLED to true,
        SUBS_CHANNEL_QUALITY_ENABLED to true,
        SUBS_NEW_VIDEO_NOTIFY_ENABLED to false,
        SUBS_OLDEST_FIRST_ENABLED to true,
        SUBS_PLAY_ALL_ENABLED to true,
        SUBS_PERIODIC_REFRESH_ENABLED to false,
        SUBS_CONTINUE_WATCHING_ENABLED to true,
        SUBS_BLOCKER_ENABLED to true,
        SUBS_FOLLOWED_PLAYLIST_AUTODOWNLOAD_ENABLED to false,
        SUBS_AUTO_BACKUP_ENABLED to false,
        TRANSCRIPT_ENABLED to true,
        SEEK_PREVIEW_ENABLED to true,
        QUALITY_SPLIT_ENABLED to false,
        CODEC_PREF_ENABLED to false,
        DISABLE_HDR_ENABLED to false,
        AMOLED_ENABLED to false,
        APP_OPEN_AUTODOWNLOAD_ENABLED to false,
        HISTORY_SEARCH_ENABLED to true,
        PLAYER_SNAPSHOT_ENABLED to true,
        PLAYER_SUBTITLE_OFFSET_ENABLED to true,
        PLAYER_FRAME_STEP_ENABLED to true,
        PLAYER_AMBIENT_GLOW_ENABLED to false,
        PLAYER_BUTTON_LAYOUT_ENABLED to true,
        BACKUP_EXTERNAL_ENABLED to false,
        BACKUP_PREVIEW_ENABLED to true,
        OPML_IMPORT_ENABLED to true,
        HOME_WIDGET_ENABLED to true,
        APP_SHORTCUTS_ENABLED to true,
        CARD_SWIPE_ENABLED to false,
        HOME_CARD_SWIPE_ENABLED to false,
        APP_LOCK_ENABLED to false,
        APP_LOCK_BIOMETRIC to true,
        LAN_SYNC_ENABLED to false,
        SUBS_PROGRESS_ENABLED to true,
        SUBS_UNWATCHED_COUNT_ENABLED to true,
        ENABLE_SHOW_LIKES to true,
        ENABLE_HIDE_SHORTS to false,
        PRIVATE_BROWSING to false,
        SKIP_SPONSORS to true,
        SKIP_SELF_PROMO to true,
        SKIP_INTERACTION to true,
        SKIP_INTRO to true,
        SKIP_OUTRO to true,
        SKIP_PREVIEW to true,
        SKIP_MUSIC_OFFTOPIC to true,
        SKIP_FILLER to true,
        SKIP_POI_HIGHLIGHT to true,
        SPONSOR_COUNTDOWN to true,
        DEARROW_TITLES to false,
        DEARROW_THUMBNAILS to false,
        REMEMBER_LAST_POSITION to true,
        REMEMBER_QUALITY to true,
        ENABLE_BACKGROUND_PLAY to true,
        ENABLE_AUTOPLAY to true,
        ENABLE_PIP to true,
        ENABLE_IN_APP_MINI_PLAYER to true,
        DATA_SAVER to false,
        REMEMBER_RESIZE_MODE to false,
        REMEMBER_PLAYBACK_SPEED to false,
        USE_ORIGINAL_TITLE to false,
        GESTURE_TAP_WINDOWED to true,
        GESTURE_TAP_FULLSCREEN to true,
        GESTURE_DOUBLE_TAP_WINDOWED to true,
        GESTURE_DOUBLE_TAP_FULLSCREEN to true,
        GESTURE_LONG_PRESS_WINDOWED to true,
        GESTURE_LONG_PRESS_FULLSCREEN to true,
        GESTURE_BRIGHTNESS_WINDOWED to true,
        GESTURE_BRIGHTNESS_FULLSCREEN to true,
        GESTURE_VOLUME_WINDOWED to true,
        GESTURE_VOLUME_FULLSCREEN to true,
        GESTURE_SEEK_WINDOWED to true,
        GESTURE_SEEK_FULLSCREEN to true,
        GESTURE_FULLSCREEN_WINDOWED to true,
        GESTURE_FULLSCREEN_FULLSCREEN to true,
    )
}
