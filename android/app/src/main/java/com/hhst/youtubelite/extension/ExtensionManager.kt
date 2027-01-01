package com.hhst.youtubelite.extension

import android.util.Log
import com.hhst.youtubelite.diagnostics.AppLog

/** [PrefStore]-backed toggle store under the `preferences:` prefix. */
class ExtensionManager(private val store: PrefStore) {

    init {
        seedDefaults()
        AppLog.registerSnapshot("controlled_settings") { allPreferences() + mapOf("haptic_strength" to hapticStrength()) }
    }

    private val listeners = mutableListOf<(String) -> Unit>()

    /**
     * Notifies [listener] whenever a toggle actually flips. Listeners that
     * touch WebView should hop to the main thread themselves.
     */
    fun addOnChangedListener(listener: (String) -> Unit) {
        synchronized(listeners) { listeners += listener }
    }

    fun removeOnChangedListener(listener: (String) -> Unit) {
        synchronized(listeners) { listeners -= listener }
    }

    private fun notifyChanged(key: String) {
        val toCall = synchronized(listeners) { listeners.toList() }
        toCall.forEach {
            runCatching { it(key) }
                .onFailure { AppLog.event(AppLog.Category.EXTENSION, "preference_listener_failed", mapOf("key" to key.takeIf { it in PreferenceKeys.DEFAULTS || it == "*" }), it) }
        }
    }

    fun isEnabled(key: String): Boolean {
        val pref = prefKey(key)
        val default = PreferenceKeys.DEFAULTS[key] == true
        return store.getBool(pref, default)
    }

    fun setEnabled(key: String, enabled: Boolean) {
        val pref = prefKey(key)
        val default = PreferenceKeys.DEFAULTS[key] == true
        val previous = if (store.contains(pref)) store.getBool(pref, default) else default
        store.putBool(pref, enabled)
        if (previous != enabled) {
            if (key in PreferenceKeys.DEFAULTS) AppLog.event(AppLog.Category.EXTENSION, "preference_changed", mapOf("key" to key, "before" to previous, "after" to enabled))
            bumpVersion()
            notifyChanged(key)
        }
    }

    fun resetToDefault() {
        val changedKeys = mutableListOf<String>()
        if (hapticStrength() != 30) changedKeys += PreferenceKeys.HAPTIC_STRENGTH
        store.putLong(prefKey(PreferenceKeys.HAPTIC_STRENGTH), 30L)
        for ((key, value) in PreferenceKeys.DEFAULTS) {
            val pref = prefKey(key)
            if (!store.contains(pref) || store.getBool(pref, value) != value) {
                changedKeys += key
            }
            store.putBool(pref, value)
        }
        if (changedKeys.isNotEmpty()) {
            AppLog.event(AppLog.Category.EXTENSION, "preferences_reset", mapOf("changed_keys" to changedKeys, "changed_count" to changedKeys.size))
            bumpVersion()
            notifyChanged("*")
        }
    }

    fun allPreferences(): Map<String, Boolean> =
        PreferenceKeys.DEFAULTS.keys.associateWith { isEnabled(it) }

    fun importPreferences(values: Map<String, Boolean>, haptic: Int?) {
        val changedKeys = mutableListOf<String>()
        if (haptic != null) {
            val next = haptic.coerceIn(0, 100)
            if (next != hapticStrength()) changedKeys += PreferenceKeys.HAPTIC_STRENGTH
            store.putLong(prefKey(PreferenceKeys.HAPTIC_STRENGTH), next.toLong())
        }
        for ((key, value) in values) {
            if (key !in PreferenceKeys.DEFAULTS) continue
            val pref = prefKey(key)
            if (!store.contains(pref) || store.getBool(pref, value) != value) {
                changedKeys += key
            }
            store.putBool(pref, value)
        }
        if (changedKeys.isNotEmpty()) {
            AppLog.event(AppLog.Category.EXTENSION, "preferences_imported", mapOf("changed_keys" to changedKeys, "changed_count" to changedKeys.size))
            bumpVersion()
            notifyChanged("*")
        }
    }

    fun hapticStrength(): Int = store.getLong(prefKey(PreferenceKeys.HAPTIC_STRENGTH), 30L).coerceIn(0, 100).toInt()

    fun setHapticStrength(value: Int) {
        val next = value.coerceIn(0, 100)
        if (next == hapticStrength()) return
        val previous = hapticStrength()
        store.putLong(prefKey(PreferenceKeys.HAPTIC_STRENGTH), next.toLong())
        AppLog.event(AppLog.Category.EXTENSION, "preference_changed", mapOf("key" to PreferenceKeys.HAPTIC_STRENGTH, "before" to previous, "after" to next))
        bumpVersion()
        notifyChanged(PreferenceKeys.HAPTIC_STRENGTH)
    }

    /** Persisted appearance; System follows the OS. Applied by [AppAppearance] at startup. */
    fun themeMode(): com.hhst.youtubelite.ui.theme.ThemeMode =
        com.hhst.youtubelite.ui.theme.ThemeMode.entries.getOrElse(
            store.getLong(prefKey(PreferenceKeys.THEME_MODE), 0L).toInt()) { com.hhst.youtubelite.ui.theme.ThemeMode.System }

    fun setThemeMode(mode: com.hhst.youtubelite.ui.theme.ThemeMode) {
        if (mode == themeMode()) return
        val previous = themeMode()
        store.putLong(prefKey(PreferenceKeys.THEME_MODE), mode.ordinal.toLong())
        AppLog.event(AppLog.Category.EXTENSION, "preference_changed",
            mapOf("key" to PreferenceKeys.THEME_MODE, "before" to previous.name, "after" to mode.name))
        bumpVersion()
        notifyChanged(PreferenceKeys.THEME_MODE)
    }

    /** Persisted app language as a BCP-47 tag; empty means "follow the system". */
    fun appLanguage(): String = store.getString(prefKey(PreferenceKeys.APP_LANGUAGE), "")

    fun setAppLanguage(tag: String) {
        if (tag == appLanguage()) return
        val previous = appLanguage()
        store.putString(prefKey(PreferenceKeys.APP_LANGUAGE), tag)
        AppLog.event(AppLog.Category.EXTENSION, "preference_changed",
            mapOf("key" to PreferenceKeys.APP_LANGUAGE, "before" to previous, "after" to tag))
        bumpVersion()
        notifyChanged(PreferenceKeys.APP_LANGUAGE)
    }

    fun version(): Long = store.getLong(KEY_VERSION, 0L)

    // --- Subscriptions additions ---
    /** Global last-N-days window, 0..90, default 7. 0 = All time (no window). */
    fun subsWindowDays(): Int = store.getLong(prefKey(PreferenceKeys.SUBS_WINDOW_DAYS), 7L).toInt().coerceIn(0, 90)
    fun setSubsWindowDays(days: Int) {
        val next = days.coerceIn(0, 90)
        if (next == subsWindowDays()) return
        store.putLong(prefKey(PreferenceKeys.SUBS_WINDOW_DAYS), next.toLong())
        bumpVersion(); notifyChanged(PreferenceKeys.SUBS_WINDOW_DAYS)
    }
    /** Per-channel window override; 0 = use the global window, -1 = All time for this channel. */
    fun subsWindowDaysFor(channelId: String): Int =
        store.getLong(prefKey(PreferenceKeys.SUBS_WINDOW_DAYS + "_" + channelId), 0L).toInt().coerceIn(-1, 90)
    fun setSubsWindowDaysFor(channelId: String, days: Int) {
        val next = days.coerceIn(-1, 90)
        store.putLong(prefKey(PreferenceKeys.SUBS_WINDOW_DAYS + "_" + channelId), next.toLong())
        bumpVersion(); notifyChanged(PreferenceKeys.SUBS_WINDOW_DAYS)
    }
    /** Remembered top section filter of the feed: "all" | "videos" | "shorts" | "playlists".
     *  Default "videos" (mod.23): the feed opens on videos only until Ahmad picks another. */
    fun subsSectionFilter(): String = store.getString(prefKey("subs_section_filter"), "videos")
    fun setSubsSectionFilter(key: String) {
        val next = key.trim().ifBlank { "all" }
        val k = prefKey("subs_section_filter")
        if (store.getString(k, "videos") == next) return
        store.putString(k, next)
        bumpVersion(); notifyChanged("subs_section_filter")
    }
    fun effectiveSubsWindowDays(channelId: String?): Int {
        val per = if (channelId.isNullOrBlank()) 0 else subsWindowDaysFor(channelId)
        return when {
            per == -1 -> 0
            per > 0 -> per
            else -> subsWindowDays()
        }
    }
    /** Per-channel section hide, section = "videos" | "shorts" | "playlists". */
    fun isSubsSectionHidden(channelId: String, section: String): Boolean =
        store.getBool(prefKey("subs_hide_section_" + channelId + "_" + section), false)
    fun setSubsSectionHidden(channelId: String, section: String, hidden: Boolean) {
        store.putBool(prefKey("subs_hide_section_" + channelId + "_" + section), hidden)
        // Keep the hidden-channel id set in sync: an id joins when its first
        // section is hidden and leaves when its last section is shown again,
        // so Settings can list hidden channels without the directory.
        val ids = subsHiddenChannelIds().toMutableSet()
        if (hidden) ids += channelId
        else if (listOf("videos", "shorts", "playlists").none { isSubsSectionHidden(channelId, it) }) ids -= channelId
        setSubsHiddenChannelIds(ids)
        bumpVersion(); notifyChanged("subs_hide_section")
    }
    /** Channels with any hidden section, as ids. */
    fun subsHiddenChannelIds(): Set<String> =
        store.getString(prefKey("subs_hidden_channel_ids"), "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    private fun setSubsHiddenChannelIds(ids: Set<String>) {
        store.putString(prefKey("subs_hidden_channel_ids"), ids.joinToString(","))
    }
    /** Display name remembered when a channel is hidden, so Settings can list
     *  it by name without loading the channel directory. */
    fun subsHiddenChannelName(channelId: String): String =
        store.getString(prefKey("subs_hidden_channel_name_" + channelId), "")
    fun setSubsHiddenChannelName(channelId: String, name: String) {
        if (name.isBlank()) return
        store.putString(prefKey("subs_hidden_channel_name_" + channelId), name)
    }
    /** Header behaviour in Subscriptions: 0 = Pinned (default), 1 = Collapsing. */
    fun subsHeaderMode(): Int =
        store.getLong(prefKey(PreferenceKeys.SUBS_HEADER_MODE), 0L).toInt().coerceIn(0, 1)
    fun subsHeaderCollapsing(): Boolean = subsHeaderMode() == 1
    fun setSubsHeaderMode(mode: Int) {
        val next = mode.coerceIn(0, 1)
        if (next == subsHeaderMode()) return
        store.putLong(prefKey(PreferenceKeys.SUBS_HEADER_MODE), next.toLong())
        bumpVersion(); notifyChanged(PreferenceKeys.SUBS_HEADER_MODE)
    }
    /** Pill-row design in Subscriptions (window chips + section filter):
     *  0 = Pills (default), 1 = Segmented, 2 = Compact. */
    fun subsPillDesign(): Int =
        store.getLong(prefKey(PreferenceKeys.SUBS_PILL_DESIGN), 0L).toInt().coerceIn(0, 2)
    fun setSubsPillDesign(design: Int) {
        val next = design.coerceIn(0, 2)
        if (next == subsPillDesign()) return
        store.putLong(prefKey(PreferenceKeys.SUBS_PILL_DESIGN), next.toLong())
        bumpVersion(); notifyChanged(PreferenceKeys.SUBS_PILL_DESIGN)
    }
    /** Subscriptions feed layout: 0 = Current grid (default), 1 = List, 2 = Large cards. */
    fun subsFeedLayout(): Int =
        store.getLong(prefKey(PreferenceKeys.SUBS_FEED_LAYOUT), 0L).toInt().coerceIn(0, 2)
    fun setSubsFeedLayout(layout: Int) {
        val next = layout.coerceIn(0, 2)
        if (next == subsFeedLayout()) return
        store.putLong(prefKey(PreferenceKeys.SUBS_FEED_LAYOUT), next.toLong())
        bumpVersion(); notifyChanged(PreferenceKeys.SUBS_FEED_LAYOUT)
    }
    /** App-wide font size as a percent (85/100/115/130), default 100.
     *  Read by the app theme on every resume, so a change in Settings
     *  applies when coming back to any screen. */
    fun appFontScale(): Int =
        store.getLong(prefKey(PreferenceKeys.APP_FONT_SCALE), 100L).toInt().coerceIn(75, 150)
    fun setAppFontScale(percent: Int) {
        val next = listOf(85, 100, 115, 130).minByOrNull { kotlin.math.abs(it - percent) } ?: 100
        if (next == appFontScale()) return
        store.putLong(prefKey(PreferenceKeys.APP_FONT_SCALE), next.toLong())
        bumpVersion(); notifyChanged(PreferenceKeys.APP_FONT_SCALE)
    }
    /** Auto-download network mode: 0 = Wi-Fi only (default), 1 = any network. */
    fun subsAutoDownloadNetwork(): Int =
        store.getLong(prefKey(PreferenceKeys.SUBS_AUTO_DOWNLOAD_NETWORK), 0L).toInt().coerceIn(0, 1)
    fun setSubsAutoDownloadNetwork(mode: Int) {
        val next = mode.coerceIn(0, 1)
        if (next == subsAutoDownloadNetwork()) return
        store.putLong(prefKey(PreferenceKeys.SUBS_AUTO_DOWNLOAD_NETWORK), next.toLong())
        bumpVersion(); notifyChanged(PreferenceKeys.SUBS_AUTO_DOWNLOAD_NETWORK)
    }
    /** Custom channel order for the avatar strip, as channel ids in strip
     *  order. Empty = the server order (channels with new content first).
     *  Written only by a drag reorder; ids that no longer exist are
     *  ignored by readers, and channels missing from the list go last
     *  in server order. */
    fun subsChannelOrder(): List<String> =
        store.getString(prefKey("subs_channel_order"), "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
    fun setSubsChannelOrder(ids: List<String>) {
        val encoded = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(",")
        val key = prefKey("subs_channel_order")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("subs_channel_order")
    }
    /** Channels whose new videos auto-download, as ids. */
    fun subsAutoDownloadChannels(): Set<String> =
        store.getString(prefKey("subs_auto_download_channels"), "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    fun setSubsAutoDownloadChannel(channelId: String, enabled: Boolean) {
        if (channelId.isBlank()) return
        val ids = subsAutoDownloadChannels().toMutableSet()
        if (enabled) ids += channelId else ids -= channelId
        val key = prefKey("subs_auto_download_channels")
        val encoded = ids.joinToString(",")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("subs_auto_download_channels")
    }
    /** Replace the whole auto-download channel set at once (backup import). */
    fun setSubsAutoDownloadChannels(ids: Set<String>) {
        val encoded = ids.map { it.trim() }.filter { it.isNotEmpty() }.toSet().joinToString(",")
        val key = prefKey("subs_auto_download_channels")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("subs_auto_download_channels")
    }
    // --- Mod.18: pinned channels, new-video notification opt-in, per-channel download quality ---
    /** Pinned channels stay first in the avatar strip, whatever the
     *  manual reorder says. Stored as a comma-separated id set, like
     *  the auto-download channel set above. */
    fun subsPinnedChannels(): Set<String> =
        store.getString(prefKey("subs_pinned_channels"), "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    fun setSubsPinnedChannel(channelId: String, pinned: Boolean) {
        if (channelId.isBlank()) return
        val ids = subsPinnedChannels().toMutableSet()
        if (pinned) ids += channelId else ids -= channelId
        val key = prefKey("subs_pinned_channels")
        val encoded = ids.joinToString(",")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("subs_pinned_channels")
    }
    /** Channels whose new uploads notify (per-channel opt-in, like
     *  auto-download). Stored as a comma-separated id set. */
    fun subsNotifyChannels(): Set<String> =
        store.getString(prefKey("subs_notify_channels"), "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    fun setSubsNotifyChannel(channelId: String, enabled: Boolean) {
        if (channelId.isBlank()) return
        val ids = subsNotifyChannels().toMutableSet()
        if (enabled) ids += channelId else ids -= channelId
        val key = prefKey("subs_notify_channels")
        val encoded = ids.joinToString(",")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("subs_notify_channels")
    }
    /** Download quality for one channel ("144p".."2160p"), or "" when
     *  unset — unset falls back to the global default quality. Stored
     *  one key per channel; only values from the download sheet's
     *  quality list are accepted. */
    fun subsDownloadQualityFor(channelId: String): String {
        val value = store.getString(prefKey("subs_download_quality_" + channelId), "")
        return if (value in SUBS_DOWNLOAD_QUALITIES) value else ""
    }
    fun setSubsDownloadQualityFor(channelId: String, quality: String?) {
        if (channelId.isBlank()) return
        val next = quality?.takeIf { it in SUBS_DOWNLOAD_QUALITIES }.orEmpty()
        val key = prefKey("subs_download_quality_" + channelId)
        if (store.getString(key, "") == next) return
        store.putString(key, next)
        bumpVersion(); notifyChanged("subs_download_quality")
    }
    /** How many channels have their own download quality set (shown in Settings). */
    fun subsChannelQualityCount(): Int {
        var count = 0
        for ((id, _) in subsChannelDirectory()) {
            if (subsDownloadQualityFor(id).isNotEmpty()) count++
        }
        return count
    }
    // --- Channel groups (mod.17) ---
    /** User-defined named groups for subscribed channels, one per line.
     *  A name is trimmed, newlines become spaces, at most 20 groups of
     *  at most 40 characters — the Settings UI enforces the same caps,
     *  these are the backstop for imports and direct writes. */
    fun subsChannelGroups(): List<String> =
        store.getString(prefKey("subs_channel_groups"), "")
            .lineSequence().map { it.trim().replace('\n', ' ') }
            .filter { it.isNotEmpty() }.distinct().take(MAX_CHANNEL_GROUPS).toList()
    fun setSubsChannelGroups(groups: List<String>) {
        val encoded = groups.map { it.trim().replace('\n', ' ') }
            .filter { it.isNotEmpty() }.distinct().take(MAX_CHANNEL_GROUPS).joinToString("\n")
        val key = prefKey("subs_channel_groups")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("subs_channel_groups")
    }
    /** Channel-logo pass (mod.31): true once a full walk over the
     *  subscription directory has saved every channel's logo. */
    fun channelLogoPassDone(): Boolean = store.getBool(prefKey("channel_logo_pass_done"), false)
    fun setChannelLogoPassDone() {
        if (channelLogoPassDone()) return
        store.putBool(prefKey("channel_logo_pass_done"), true)
    }
    /** Mod.32: when the logo pass last ran (epoch millis, 0 = never). It caps
     *  the retries, so a logo that keeps failing cannot make the app re-walk
     *  the whole directory on every refresh. */
    fun channelLogoPassAt(): Long = store.getLong(prefKey("channel_logo_pass_at"), 0L)
    fun setChannelLogoPassAt(at: Long) {
        if (store.getLong(prefKey("channel_logo_pass_at"), 0L) == at) return
        store.putLong(prefKey("channel_logo_pass_at"), at)
        bumpVersion(); notifyChanged("channel_logo_pass_at")
    }

    /** Channels whose logo could not be saved, by channel id, with the epoch
     *  millis of the attempt (mod.38). A fresh note keeps the logo pass from
     *  re-walking the whole subscription directory for a channel that has no
     *  artwork or will not answer; the note expires, so the pass tries again
     *  later instead of retrying every ten minutes. */
    fun channelLogoGiveUp(): Map<String, Long> =
        store.getString(prefKey("channel_logo_give_up"), "")
            .lineSequence()
            .mapNotNull { line ->
                val sep = line.indexOf('\u001f')
                if (sep <= 0) null else {
                    val id = line.substring(0, sep).trim()
                    val at = line.substring(sep + 1).trim().toLongOrNull() ?: 0L
                    if (id.isEmpty() || at <= 0L) null else id to at
                }
            }
            .toMap()

    fun setChannelLogoGiveUp(notes: Map<String, Long>) {
        val encoded = notes.entries.sortedBy { it.key }
            .filter { (id, at) -> id.isNotBlank() && at > 0L }
            .joinToString("\n") { (id, at) -> id.trim() + '\u001f' + at.toString() }
        val key = prefKey("channel_logo_give_up")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("channel_logo_give_up")
    }

    /** Saved channel logos, by channel id (mod.32): one line per channel,
     *  "channelId\u001furl". Keyed by id, not by name or by URL, so a renamed
     *  channel or a rotated artwork URL never loses the logo already saved
     *  for it - and a logo is dropped only when its channel id is really
     *  gone from the subscriptions (a complete walk no longer contains it). */
    fun subsChannelLogoUrls(): Map<String, String> =
        store.getString(prefKey("subs_channel_logo_urls"), "")
            .lineSequence()
            .mapNotNull { line ->
                val sep = line.indexOf('\u001f')
                if (sep <= 0) null else line.substring(0, sep).trim() to normalizeAvatarUrl(line.substring(sep + 1).trim())
            }
            .filter { (id, url) -> id.isNotEmpty() && url.isNotEmpty() }
            .toMap()
    fun setSubsChannelLogoUrls(logos: Map<String, String>) {
        val encoded = logos
            .filter { (id, url) -> id.isNotBlank() && url.isNotBlank() }
            .entries.sortedBy { (id, _) -> id }
            .joinToString("\n") { (id, url) -> id.trim() + '\u001f' + normalizeAvatarUrl(url.trim()) }
        val key = prefKey("subs_channel_logo_urls")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("subs_channel_logo_urls")
    }

    /** The group one channel belongs to, or "" when it is in no group. */
    fun subsGroupOf(channelId: String): String =
        store.getString(prefKey("subs_group_of_" + channelId), "").trim()
    fun setSubsGroupOf(channelId: String, group: String?) {
        if (channelId.isBlank()) return
        val next = group?.trim().orEmpty()
        val key = prefKey("subs_group_of_" + channelId)
        if (store.getString(key, "") == next) return
        store.putString(key, next)
        bumpVersion(); notifyChanged("subs_channel_groups")
    }
    /** Rename a group and re-point every channel assigned to it. */
    fun renameSubsChannelGroup(oldName: String, newName: String) {
        val old = oldName.trim()
        val new = newName.trim().replace('\n', ' ')
        if (old.isEmpty() || new.isEmpty() || old == new) return
        val groups = subsChannelGroups()
        if (old !in groups || new in groups) return
        val directoryIds = subsChannelDirectory().map { it.first } +
            subsHiddenChannelIds() + subsAutoDownloadChannels()
        for (id in directoryIds.distinct()) {
            if (subsGroupOf(id) == old) store.putString(prefKey("subs_group_of_" + id), new)
        }
        setSubsChannelGroups(groups.map { if (it == old) new else it })
    }
    /** Delete a group; its channels become ungrouped (nothing is hidden). */
    fun deleteSubsChannelGroup(name: String) {
        val target = name.trim()
        if (target.isEmpty()) return
        val groups = subsChannelGroups()
        if (target !in groups) return
        val directoryIds = subsChannelDirectory().map { it.first } +
            subsHiddenChannelIds() + subsAutoDownloadChannels()
        for (id in directoryIds.distinct()) {
            if (subsGroupOf(id) == target) store.putString(prefKey("subs_group_of_" + id), "")
        }
        setSubsChannelGroups(groups.filter { it != target })
    }
    /**
     * Bulk restore of the mod Subscriptions state from a settings backup
     * (mod.17): channel order, auto-download channels, hidden sections +
     * names, channel groups + assignments, and (mod.20) pinned channels.
     * Merge semantics, like [importPreferences]: only what the backup
     * carries is written, the rest is left alone. One version bump + one
     * notification, so an import does not spam listeners. Null arguments
     * are skipped. Watched videos and snoozed channels are NOT restored
     * here — they live in Context-owned stores this manager cannot
     * reach, so [SettingsBackup.apply] restores them itself when it
     * has a Context (see SubsBackupStores.kt).
     */
    fun importSubsState(
        channelOrder: List<String>? = null,
        autoDownloadChannels: Set<String>? = null,
        hiddenSections: Map<String, List<String>>? = null,
        hiddenChannelNames: Map<String, String>? = null,
        channelGroups: List<String>? = null,
        groupOf: Map<String, String>? = null,
        pinnedChannels: Set<String>? = null,
    ) {
        var changed = false
        if (channelOrder != null) {
            val encoded = channelOrder.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(",")
            val key = prefKey("subs_channel_order")
            if (store.getString(key, "") != encoded) { store.putString(key, encoded); changed = true }
        }
        if (autoDownloadChannels != null) {
            val encoded = autoDownloadChannels.map { it.trim() }.filter { it.isNotEmpty() }.toSet().joinToString(",")
            val key = prefKey("subs_auto_download_channels")
            if (store.getString(key, "") != encoded) { store.putString(key, encoded); changed = true }
        }
        if (pinnedChannels != null) {
            // Mod.20: the backup carries the whole pinned set, so it
            // replaces it — same shape as the auto-download set above.
            val encoded = pinnedChannels.map { it.trim() }.filter { it.isNotEmpty() }.toSet().joinToString(",")
            val key = prefKey("subs_pinned_channels")
            if (store.getString(key, "") != encoded) { store.putString(key, encoded); changed = true }
        }
        if (hiddenSections != null) {
            val ids = subsHiddenChannelIds().toMutableSet()
            for ((channelId, sections) in hiddenSections) {
                if (channelId.isBlank()) continue
                var anyHidden = false
                for (section in listOf("videos", "shorts", "playlists")) {
                    val hidden = section in sections
                    val key = prefKey("subs_hide_section_" + channelId + "_" + section)
                    if (store.getBool(key, false) != hidden) { store.putBool(key, hidden); changed = true }
                    if (hidden) anyHidden = true
                }
                if (anyHidden) ids += channelId else ids -= channelId
            }
            val idsKey = prefKey("subs_hidden_channel_ids")
            val idsEncoded = ids.joinToString(",")
            if (store.getString(idsKey, "") != idsEncoded) { store.putString(idsKey, idsEncoded); changed = true }
        }
        if (hiddenChannelNames != null) {
            for ((channelId, name) in hiddenChannelNames) {
                if (channelId.isBlank() || name.isBlank()) continue
                val key = prefKey("subs_hidden_channel_name_" + channelId)
                if (store.getString(key, "") != name) { store.putString(key, name); changed = true }
            }
        }
        if (channelGroups != null) {
            val encoded = channelGroups.map { it.trim().replace('\n', ' ') }
                .filter { it.isNotEmpty() }.distinct().take(MAX_CHANNEL_GROUPS).joinToString("\n")
            val key = prefKey("subs_channel_groups")
            if (store.getString(key, "") != encoded) { store.putString(key, encoded); changed = true }
        }
        if (groupOf != null) {
            // An assignment only lands when its group exists (after the
            // groups above were applied) — a stale name from a
            // hand-edited backup must not invent an invisible group.
            val known = subsChannelGroups().toSet()
            for ((channelId, group) in groupOf) {
                if (channelId.isBlank()) continue
                val next = group.trim()
                if (next.isNotEmpty() && next !in known) continue
                val key = prefKey("subs_group_of_" + channelId)
                if (store.getString(key, "") != next) { store.putString(key, next); changed = true }
            }
        }
        if (changed) {
            bumpVersion()
            notifyChanged("*")
        }
    }
    /**
     * The subscribed-channel directory (id + name, in directory order),
     * persisted so Settings can list ALL channels without loading the
     * directory itself. One line per channel: "id\u001fname". Written by
     * the Subscriptions ViewModel whenever it loads channels; only
     * rewritten when it actually changed.
     */
    fun subsChannelDirectory(): List<Pair<String, String>> =
        store.getString(prefKey("subs_channel_directory"), "")
            .lineSequence()
            .mapNotNull { line ->
                val sep = line.indexOf('\u001f')
                if (sep <= 0) null else line.substring(0, sep).trim() to line.substring(sep + 1).trim()
            }
            .filter { (id, name) -> id.isNotEmpty() && name.isNotEmpty() }
            .toList()
    fun setSubsChannelDirectory(channels: List<Pair<String, String>>) {
        val encoded = channels
            .filter { (id, name) -> id.isNotBlank() && name.isNotBlank() }
            .distinctBy { (id, _) -> id }
            .joinToString("\n") { (id, name) -> id.trim() + '\u001f' + name.trim().replace('\n', ' ') }
        val key = prefKey("subs_channel_directory")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("subs_channel_directory")
    }

    /**
     * Channel avatar URLs by channel NAME (mod.19 item 3): the Downloads
     * grouping only knows the channel name (no id), so the avatar URL is
     * recorded here when Subscriptions loads channels — keyed by name,
     * like the grouping itself. One line per channel: "name\u001furl".
     * Written by the Subscriptions ViewModel next to the directory.
     * URLs are stored (and re-read) in https form: channel artwork
     * sometimes arrives protocol-relative ("//..."), and the thumbnail
     * layer requires an https scheme — a stored "//..." URL would
     * silently fetch nothing (mod.21 fix, item 1).
     */
    /**
     * mod.42: the map is keyed by the channel name NORMALISED (trimmed and
     * lowercased), and every read normalises the name it looks up. It used to
     * be keyed by the directory's raw name while two readers lowercased only
     * the name they were looking for, so a channel with a capital in it
     * ("aCookieGod", "3li Boltx") never matched and its logo was never saved.
     */
    fun subsChannelAvatars(): Map<String, String> =
        store.getString(prefKey("subs_channel_avatars"), "")
            .lineSequence()
            .mapNotNull { line ->
                val sep = line.indexOf('\u001f')
                if (sep <= 0) null else normalizeChannelName(line.substring(0, sep)) to
                    normalizeAvatarUrl(line.substring(sep + 1).trim())
            }
            .filter { (name, url) -> name.isNotEmpty() && url.isNotEmpty() }
            .toMap()
    fun setSubsChannelAvatars(avatars: Map<String, String>) {
        val encoded = avatars
            .filter { (name, url) -> name.isNotBlank() && url.isNotBlank() }
            .entries.sortedBy { (name, _) -> normalizeChannelName(name) }
            .joinToString("\n") { (name, url) -> normalizeChannelName(name) + '\u001f' + normalizeAvatarUrl(url.trim()) }
        val key = prefKey("subs_channel_avatars")
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("subs_channel_avatars")
    }


    /** Protocol-relative ("//...") artwork URLs become https: URLs (see
     *  subsChannelAvatars). */
    private fun normalizeAvatarUrl(url: String): String =
        if (url.startsWith("//")) "https:$url" else url

    // --- Atlas order #2 additions ---
    private fun longPref(key: String, default: Long, range: IntRange): Int =
        store.getLong(prefKey(key), default).toInt().coerceIn(range)
    private fun setLongPref(key: String, value: Int, range: IntRange) {
        val next = value.coerceIn(range)
        if (store.getLong(prefKey(key), Long.MIN_VALUE) == next.toLong()) return
        store.putLong(prefKey(key), next.toLong())
        bumpVersion(); notifyChanged(key)
    }
    /** Transcript network policy: 0 = Wi-Fi only, 1 = Wi-Fi + data (default), 2 = never. */
    fun transcriptNetwork(): Int = longPref(PreferenceKeys.TRANSCRIPT_NETWORK, 1L, 0..2)
    fun setTranscriptNetwork(mode: Int) = setLongPref(PreferenceKeys.TRANSCRIPT_NETWORK, mode, 0..2)
    /** Default playback quality on Wi-Fi ("720p" etc.), "" = Auto. Only used while the split toggle is on. */
    fun qualityWifi(): String = store.getString(prefKey("quality_wifi"), "")
        .takeIf { it in PLAYBACK_QUALITIES }.orEmpty()
    fun setQualityWifi(quality: String) = setQualityPref("quality_wifi", quality)
    /** Default playback quality on mobile data, "" = Auto. */
    fun qualityData(): String = store.getString(prefKey("quality_data"), "")
        .takeIf { it in PLAYBACK_QUALITIES }.orEmpty()
    fun setQualityData(quality: String) = setQualityPref("quality_data", quality)
    private fun setQualityPref(key: String, quality: String) {
        val next = quality.takeIf { it in PLAYBACK_QUALITIES }.orEmpty()
        if (store.getString(prefKey(key), "") == next) return
        store.putString(prefKey(key), next)
        bumpVersion(); notifyChanged(key)
    }
    /** Preferred codec: 0 = AV1, 1 = VP9, 2 = H.264. Only used while its toggle is on. */
    fun codecPref(): Int = longPref(PreferenceKeys.CODEC_PREF, 0L, 0..2)
    fun setCodecPref(codec: Int) = setLongPref(PreferenceKeys.CODEC_PREF, codec, 0..2)
    /** App design: 0 = current (default), 1 = glass. */
    fun appDesign(): Int = longPref(PreferenceKeys.APP_DESIGN, 0L, 0..1)
    fun setAppDesign(design: Int) = setLongPref(PreferenceKeys.APP_DESIGN, design, 0..1)
    /** Accent colour index, 0 = app default (see Order2Theme.ACCENTS). */
    fun accentColor(): Int = longPref(PreferenceKeys.ACCENT_COLOR, 0L, 0..8)
    fun setAccentColor(index: Int) = setLongPref(PreferenceKeys.ACCENT_COLOR, index, 0..8)
    /** App-open auto-download network policy: 0 = Wi-Fi only (default), 1 = Wi-Fi + data, 2 = never. */
    fun appOpenAutoDownloadNetwork(): Int =
        longPref(PreferenceKeys.APP_OPEN_AUTODOWNLOAD_NETWORK, 0L, 0..2)
    fun setAppOpenAutoDownloadNetwork(mode: Int) =
        setLongPref(PreferenceKeys.APP_OPEN_AUTODOWNLOAD_NETWORK, mode, 0..2)

    // --- mod.63 second approved batch (suggestions 16, 17, 21, 22, 43) ---
    /** Suggestion 16 save place: 0 = gallery (default), 1 = app files only. */
    fun playerSnapshotLocation(): Int =
        longPref(PreferenceKeys.PLAYER_SNAPSHOT_LOCATION, 0L, 0..1)
    fun setPlayerSnapshotLocation(location: Int) =
        setLongPref(PreferenceKeys.PLAYER_SNAPSHOT_LOCATION, location, 0..1)
    /** Suggestion 22 glow strength: 0 = soft, 1 = medium (default), 2 = strong. */
    fun ambientGlowStrength(): Int =
        longPref(PreferenceKeys.PLAYER_AMBIENT_GLOW_STRENGTH, 1L, 0..2)
    fun setAmbientGlowStrength(strength: Int) =
        setLongPref(PreferenceKeys.PLAYER_AMBIENT_GLOW_STRENGTH, strength, 0..2)
    /** Suggestion 43 stored top-bar button layout; "" = the original layout. */
    fun playerButtonLayout(): String =
        store.getString(prefKey(PreferenceKeys.PLAYER_BUTTON_LAYOUT), "")
    fun setPlayerButtonLayout(layout: String) {
        val key = prefKey(PreferenceKeys.PLAYER_BUTTON_LAYOUT)
        if (store.getString(key, "") == layout) return
        store.putString(key, layout)
        bumpVersion(); notifyChanged(PreferenceKeys.PLAYER_BUTTON_LAYOUT)
    }
    /**
     * Suggestion 17 subtitle timing offset for one video, in ms
     * (positive = subtitles later). Stored per video id, like the
     * per-channel subscription window above; 0 = untouched sync.
     */
    fun subtitleOffsetMs(videoId: String): Long =
        if (videoId.isBlank()) 0L
        else store.getLong(prefKey("player_subtitle_offset_$videoId"), 0L)
            .coerceIn(-5_000L, 5_000L)
    fun setSubtitleOffsetMs(videoId: String, offsetMs: Long) {
        if (videoId.isBlank()) return
        store.putLong(
            prefKey("player_subtitle_offset_$videoId"),
            offsetMs.coerceIn(-5_000L, 5_000L),
        )
    }

    // --- mod.64 third approved batch (suggestions 36, 39, 40) ---
    /** Suggestion 36 period index: 0 = daily (default), 1 = every 3 days, 2 = weekly. */
    fun backupExternalPeriod(): Int =
        longPref(PreferenceKeys.BACKUP_EXTERNAL_PERIOD, 0L, 0..2)
    fun setBackupExternalPeriod(period: Int) =
        setLongPref(PreferenceKeys.BACKUP_EXTERNAL_PERIOD, period, 0..2)
    /** Suggestion 36 copies kept in the chosen folder (default 3). */
    fun backupExternalKeep(): Int =
        longPref(PreferenceKeys.BACKUP_EXTERNAL_KEEP, 3L, 1..20)
    fun setBackupExternalKeep(keep: Int) =
        setLongPref(PreferenceKeys.BACKUP_EXTERNAL_KEEP, keep, 1..20)
    /** Suggestion 36 chosen folder, SAF tree uri as a string; "" = none. */
    fun backupExternalFolder(): String =
        store.getString(prefKey(PreferenceKeys.BACKUP_EXTERNAL_FOLDER), "")
    fun setBackupExternalFolder(uri: String) {
        val key = prefKey(PreferenceKeys.BACKUP_EXTERNAL_FOLDER)
        if (store.getString(key, "") == uri) return
        store.putString(key, uri)
        bumpVersion(); notifyChanged(PreferenceKeys.BACKUP_EXTERNAL_FOLDER)
    }
    /** Suggestion 36 last run outcome, "epochMillis|ok" / "epochMillis|failed"; "" = never ran. */
    fun backupExternalLast(): String =
        store.getString(prefKey("backup_external_last"), "")
    fun setBackupExternalLast(value: String) =
        store.putString(prefKey("backup_external_last"), value)
    /** Suggestion 39 widget network policy: 0 = manual (default), 1 = Wi-Fi, 2 = any. */
    fun homeWidgetNetwork(): Int =
        longPref(PreferenceKeys.HOME_WIDGET_NETWORK, 0L, 0..2)
    fun setHomeWidgetNetwork(mode: Int) =
        setLongPref(PreferenceKeys.HOME_WIDGET_NETWORK, mode, 0..2)
    /** Suggestion 40 shortcut selection string; "" = all four (the default). */
    fun appShortcutsSelection(): String =
        store.getString(prefKey(PreferenceKeys.APP_SHORTCUTS_SELECTION), "")
    fun setAppShortcutsSelection(selection: String) {
        val key = prefKey(PreferenceKeys.APP_SHORTCUTS_SELECTION)
        if (store.getString(key, "") == selection) return
        store.putString(key, selection)
        bumpVersion(); notifyChanged(PreferenceKeys.APP_SHORTCUTS_SELECTION)
    }

    // --- mod.65 fourth (last) approved batch (suggestions 42, 46, 47, 50) ---
    /** Suggestion 42 swipe actions: 0 none, 1 hide, 2 watched,
     *  3 watch later, 4 download, 5 save to playlist (mod.71).
     *  Right defaults to none; left defaults to the playlist action
     *  (into «التحميل لاحقًا») instead of Watch Later. The toggles
     *  themselves stay OFF by default, Home's included. */
    fun cardSwipeRight(): Int = longPref(PreferenceKeys.CARD_SWIPE_RIGHT, 0L, 0..5)
    fun setCardSwipeRight(action: Int) =
        setLongPref(PreferenceKeys.CARD_SWIPE_RIGHT, action, 0..5)
    fun cardSwipeLeft(): Int = longPref(PreferenceKeys.CARD_SWIPE_LEFT,
        SwipeCardAction.PLAYLIST.ordinal.toLong(), 0..5)
    fun setCardSwipeLeft(action: Int) =
        setLongPref(PreferenceKeys.CARD_SWIPE_LEFT, action, 0..5)
    /** mod.70: Home swipe actions, independent of Subscriptions. */
    fun homeCardSwipeRight(): Int = longPref(PreferenceKeys.HOME_CARD_SWIPE_RIGHT, 0L, 0..5)
    fun setHomeCardSwipeRight(action: Int) =
        setLongPref(PreferenceKeys.HOME_CARD_SWIPE_RIGHT, action, 0..5)
    fun homeCardSwipeLeft(): Int = longPref(PreferenceKeys.HOME_CARD_SWIPE_LEFT,
        SwipeCardAction.PLAYLIST.ordinal.toLong(), 0..5)
    fun setHomeCardSwipeLeft(action: Int) =
        setLongPref(PreferenceKeys.HOME_CARD_SWIPE_LEFT, action, 0..5)

    // --- mod.71: swipe playlists ---
    /** Where one slot's PLAYLIST swipe saves; default is the shared
     *  «التحميل لاحقًا» playlist for every slot until changed. */
    fun swipePlaylistTarget(slot: SwipePlaylistSlot): SwipePlaylistTarget =
        SwipePlaylistTarget.decode(
            store.getString(prefKey("swipe_playlist_${slot.key}"), ""))
    fun setSwipePlaylistTarget(slot: SwipePlaylistSlot, target: SwipePlaylistTarget) {
        val key = prefKey("swipe_playlist_${slot.key}")
        val encoded = target.encode()
        if (store.getString(key, "") == encoded) return
        store.putString(key, encoded)
        bumpVersion(); notifyChanged("swipe_playlist_${slot.key}")
    }
    /** The «التحميل لاحقًا» playlist's current name (renameable). */
    fun downloadLaterTitle(): String =
        store.getString(prefKey("download_later_title"), "")
            .ifBlank { SwipePlaylistLogic.DOWNLOAD_LATER_DEFAULT_TITLE }
    fun setDownloadLaterTitle(title: String) {
        val clean = SwipePlaylistLogic.cleanTitle(title)
        if (clean.isEmpty()) return
        val key = prefKey("download_later_title")
        if (store.getString(key, "") == clean) return
        store.putString(key, clean)
        bumpVersion(); notifyChanged("download_later_title")
    }
    /** The created «التحميل لاحقًا» playlist id; "" = not created yet,
     *  so the first need (or Settings) creates it fresh and empty. */
    fun downloadLaterPlaylistId(): String =
        store.getString(prefKey("download_later_playlist_id"), "")
    fun setDownloadLaterPlaylistId(id: String) {
        val key = prefKey("download_later_playlist_id")
        if (store.getString(key, "") == id) return
        store.putString(key, id)
        bumpVersion(); notifyChanged("download_later_playlist_id")
    }
    /** Suggestion 46 re-lock idle index: 0 fresh open only (default),
     *  1/2/3/4 = 1/5/15/30 minutes away. See AppLockLogic. */
    fun appLockIdle(): Int = longPref(PreferenceKeys.APP_LOCK_IDLE, 0L, 0..4)
    fun setAppLockIdle(mode: Int) =
        setLongPref(PreferenceKeys.APP_LOCK_IDLE, mode, 0..4)
    /** Suggestion 47 start screen: 0 Home (default), 1 Subscriptions,
     *  2 Downloads, 3 Library, 4 last screen. See StartScreenLogic. */
    fun startScreen(): Int = longPref(PreferenceKeys.START_SCREEN, 0L, 0..4)
    fun setStartScreen(screen: Int) =
        setLongPref(PreferenceKeys.START_SCREEN, screen, 0..4)
    /** Suggestion 47: the last main screen used ("home", "subs",
     *  "downloads", "library"); "" = none recorded yet. */
    fun lastMainScreen(): String =
        store.getString(prefKey("last_main_screen"), "")
    fun setLastMainScreen(screen: String) {
        val key = prefKey("last_main_screen")
        if (store.getString(key, "") != screen) store.putString(key, screen)
    }
    /**
     * Suggestion 46 lock secrets. Only salted PBKDF2 hashes are stored
     * (see AppLockCrypto), never the PIN or the recovery code itself.
     * These keys are deliberately NOT in PreferenceKeys.DEFAULTS, so a
     * settings backup never carries them to another install.
     */
    fun appLockPinHash(): String = store.getString(prefKey("app_lock_pin_hash"), "")
    fun appLockRecoveryHash(): String =
        store.getString(prefKey("app_lock_recovery_hash"), "")
    fun setAppLockHashes(pinHash: String, recoveryHash: String) {
        store.putString(prefKey("app_lock_pin_hash"), pinHash)
        store.putString(prefKey("app_lock_recovery_hash"), recoveryHash)
        bumpVersion(); notifyChanged(PreferenceKeys.APP_LOCK_ENABLED)
    }
    fun clearAppLockHashes() {
        store.putString(prefKey("app_lock_pin_hash"), "")
        store.putString(prefKey("app_lock_recovery_hash"), "")
        bumpVersion(); notifyChanged(PreferenceKeys.APP_LOCK_ENABLED)
    }

    private fun seedDefaults() {
        migrateGestures()
        migrateSwipeLeftToPlaylist()
        for ((key, value) in PreferenceKeys.DEFAULTS) {
            val pref = prefKey(key)
            if (!store.contains(pref)) {
                store.putBool(pref, value)
            }
        }
    }

    /**
     * mod.71, once: a left swipe (Subscriptions or Home) that was set
     * to Watch Later now saves into the fresh «التحميل لاحقًا»
     * playlist instead. Any other stored choice stays, and choosing
     * Watch Later again later is respected — the flag stops this
     * from ever running twice. Nothing is created here; the playlist
     * is made empty on first need or from Settings.
     */
    private fun migrateSwipeLeftToPlaylist() {
        val flag = prefKey("swipe_left_playlist_migrated_v1")
        if (store.contains(flag)) return
        for (key in listOf(PreferenceKeys.CARD_SWIPE_LEFT,
            PreferenceKeys.HOME_CARD_SWIPE_LEFT)) {
            val pref = prefKey(key)
            if (!store.contains(pref)) continue
            val stored = store.getLong(pref, Long.MIN_VALUE).toInt()
            val migrated = SwipePlaylistLogic.migratedLeftAction(stored)
            if (migrated != null && migrated != stored) {
                store.putLong(pref, migrated.toLong())
            }
        }
        store.putBool(flag, true)
    }

    private fun migrateGestures() {
        if (PreferenceKeys.GESTURE_KEYS.any { store.contains(prefKey(it)) }) return
        val legacy = prefKey(PreferenceKeys.ENABLE_PLAYER_GESTURES)
        val enabled = if (store.contains(legacy)) {
            store.getBool(legacy, true)
        } else {
            true
        }
        for (gesture in PreferenceKeys.GESTURE_KEYS) {
            store.putBool(prefKey(gesture), enabled)
        }
    }

    private fun bumpVersion() {
        store.putLong(KEY_VERSION, version() + 1L)
    }

    private fun prefKey(key: String): String = "$PREFIX$key"

    private companion object {
        const val TAG = "ExtensionManager"
        const val PREFIX = "preferences:"
        const val KEY_VERSION = "preferences:version"
        /** Cap on user-defined channel groups (mod.17). */
        const val MAX_CHANNEL_GROUPS = 20
        /** Per-channel download qualities (mod.18): the same list the
         *  download sheet offers (DownloadScreens.kt). */
        val SUBS_DOWNLOAD_QUALITIES: List<String> =
            listOf("144p", "240p", "360p", "480p", "720p", "1080p", "1440p", "2160p")
        /** Default playback qualities (order #2 feature 14); "" means Auto. */
        val PLAYBACK_QUALITIES: List<String> =
            listOf("144p", "240p", "360p", "480p", "720p", "1080p", "1440p", "2160p")
    }
}

/**
 * mod.42: one place that decides what a channel name looks like as a key. The
 * avatar map used to be keyed by the directory's raw name while two readers
 * lowercased only the name they looked up, so a channel with a capital in it
 * never matched and its logo was never saved.
 */
fun normalizeChannelName(name: String): String =
    // mod.53: a non-breaking space or a doubled space in one source and a
    // plain single space in another made the same channel two different keys.
    name.replace('\u00a0', ' ').replace('\n', ' ').trim()
        .replace(Regex("\\s+"), " ").lowercase()
