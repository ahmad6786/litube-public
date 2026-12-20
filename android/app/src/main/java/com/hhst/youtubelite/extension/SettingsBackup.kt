package com.hhst.youtubelite.extension

import android.content.Context
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.diagnostics.DiagnosticOutcome
import com.hhst.youtubelite.downloader.core.DownloadPrefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class DownloadBackupData(
    val wifiOnly: Boolean? = null,
    val maxConnections: Int? = null,
    val defaultQuality: String? = null,
)

/**
 * Mod Subscriptions state (mod.17): the mod's own persisted state that
 * lives outside [PreferenceKeys.DEFAULTS] — channel order, the
 * auto-download opt-in list, the hidden-channel setup and channel
 * groups. Mod.20 adds the watched-videos list, the pinned channels and
 * the snoozed channels (with their expiry timestamps, so a snooze
 * still ends on time after a restore). All fields are optional: a
 * backup written before mod.17 has no `subscriptions` section at all
 * and still imports fine, and a backup written before mod.20 simply
 * has no watched / pinned / snoozed fields.
 */
@Serializable
data class SubsBackupData(
    val channelOrder: List<String>? = null,
    val autoDownloadChannels: List<String>? = null,
    /** Channel id -> hidden sections ("videos" / "shorts" / "playlists"). */
    val hiddenSections: Map<String, List<String>>? = null,
    val hiddenChannelNames: Map<String, String>? = null,
    val channelGroups: List<String>? = null,
    /** Channel id -> group name ("" clears the assignment). */
    val channelGroupOf: Map<String, String>? = null,
    /** Watched video ids (WatchedStore, "subs_watched"). */
    val watchedVideoIds: List<String>? = null,
    /** Pinned channel ids (ExtensionManager, "subs_pinned_channels"). */
    val pinnedChannels: List<String>? = null,
    /** Channel id -> snooze expiry, epoch millis (SnoozeStore,
     *  "subs_snooze"). An entry whose expiry already passed is
     *  dropped on restore, never re-applied. */
    val snoozedChannels: Map<String, Long>? = null,
    /** mod.64: subscribed-channel directory, one "id\u001fname" per entry,
     *  so a restore on a fresh install knows the channel names again
     *  (and the restore preview can count subscriptions). Merged on
     *  restore: entries are added/updated, never removed. Absent in
     *  backups written before mod.64, which import fine. */
    val channelDirectory: List<String>? = null,
)

@Serializable
data class SettingsBackupData(
    val schema: String? = null,
    val version: Int = 1,
    /** mod.64: when this backup was written, epoch millis; null in
     *  backups written before mod.64 (the preview says so plainly). */
    val exportedAt: Long? = null,
    val preferences: Map<String, Boolean>? = null,
    val hapticStrength: Int? = null,
    val download: DownloadBackupData? = null,
    val subscriptions: SubsBackupData? = null,
)

object SettingsBackup {
    const val SCHEMA = "litube-settings"
    /** Backups from newer app versions are refused instead of half-applied. */
    const val VERSION = 1
    // Write defaults so exports contain the complete settings schema.
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * Serialises the backup. [context] is optional so the existing
     * call sites keep compiling: when it is given, the watched-videos
     * list and the snoozed channels (both Context-owned stores, which
     * neither this object nor [ExtensionManager] can reach) are read
     * through [exportWatchedIds] / [exportSnoozedChannels] and
     * included; when it is null those two fields are left out and the
     * backup still imports fine. Pinned channels live in
     * [ExtensionManager] itself, so they are always included.
     */
    fun export(manager: ExtensionManager, downloadPrefs: DownloadPrefs, context: Context? = null): String {
        // Hidden sections, as channel id -> hidden section keys, from the
        // persisted flags (the hidden-channel id set alone cannot tell
        // WHICH sections are hidden). Candidates are every id the mod
        // knows about — the set can lag flags hidden before it existed
        // (mod.1) and never touched since.
        val candidateIds = (manager.subsHiddenChannelIds() +
            manager.subsChannelDirectory().map { it.first } +
            manager.subsChannelOrder() + manager.subsAutoDownloadChannels()).distinct()
        val hiddenSections = candidateIds.associateWith { id ->
            listOf("videos", "shorts", "playlists").filter { manager.isSubsSectionHidden(id, it) }
        }.filterValues { it.isNotEmpty() }
        val hiddenNames = candidateIds
            .mapNotNull { id -> manager.subsHiddenChannelName(id).takeIf { it.isNotBlank() }?.let { id to it } }
            .toMap()
        val groupOf = candidateIds
            .mapNotNull { id -> manager.subsGroupOf(id).takeIf { it.isNotBlank() }?.let { id to it } }
            .toMap()
        val data = SettingsBackupData(
            schema = SCHEMA,
            version = VERSION,
            exportedAt = System.currentTimeMillis(),
            preferences = manager.allPreferences(),
            hapticStrength = manager.hapticStrength(),
            download = DownloadBackupData(
                wifiOnly = downloadPrefs.wifiOnly(),
                maxConnections = downloadPrefs.maxConnections(),
                defaultQuality = downloadPrefs.defaultQuality(),
            ),
            subscriptions = SubsBackupData(
                channelOrder = manager.subsChannelOrder(),
                autoDownloadChannels = manager.subsAutoDownloadChannels().toList(),
                hiddenSections = hiddenSections,
                hiddenChannelNames = hiddenNames,
                channelGroups = manager.subsChannelGroups(),
                channelGroupOf = groupOf,
                watchedVideoIds = context?.let { exportWatchedIds(it).toList() },
                pinnedChannels = manager.subsPinnedChannels().toList(),
                snoozedChannels = context?.let { exportSnoozedChannels(it) },
                channelDirectory = manager.subsChannelDirectory()
                    .map { (id, name) -> id + '\u001f' + name },
            ),
        )
        return json.encodeToString(SettingsBackupData.serializer(), data)
    }

    fun parse(text: String): SettingsBackupData? = runCatching {
        require(text.length <= 512 * 1024) { "settings_backup_too_large" }
        val root = Json.parseToJsonElement(text) as JsonObject
        require(root["schema"]?.strictString() == SCHEMA)
        require(root["version"]?.integerIn(VERSION..VERSION) == true)
        root["exportedAt"]?.takeUnless { it is JsonNull }?.let {
            require(it.strictLong()?.let { millis -> millis > 0L } == true)
        }
        root["preferences"]?.takeUnless { it is JsonNull }?.let { preferences ->
            require(preferences is JsonObject)
            require(preferences.size <= PreferenceKeys.DEFAULTS.size + 32)
            require(preferences.values.all { it.strictBoolean() != null })
        }
        root["hapticStrength"]?.takeUnless { it is JsonNull }?.let { require(it.integerIn(0..100)) }
        root["download"]?.takeUnless { it is JsonNull }?.let { download ->
            require(download is JsonObject)
            download["wifiOnly"]?.takeUnless { it is JsonNull }?.let { require(it.strictBoolean() != null) }
            download["maxConnections"]?.takeUnless { it is JsonNull }?.let {
                require(it.integerIn(com.hhst.youtubelite.downloader.core.DownloadSettings.MIN_CONNECTIONS..
                    com.hhst.youtubelite.downloader.core.DownloadSettings.MAX_CONNECTIONS))
            }
            download["defaultQuality"]?.takeUnless { it is JsonNull }?.let {
                require(it.strictString()?.length in 1..32)
            }
        }
        // Mod Subscriptions state (mod.17): shape-checked like the rest;
        // absent in backups written before mod.17, which import fine.
        root["subscriptions"]?.takeUnless { it is JsonNull }?.let { subs ->
            require(subs is JsonObject)
            subs["channelOrder"]?.takeUnless { it is JsonNull }?.let {
                require(it is kotlinx.serialization.json.JsonArray && it.size <= 1000)
                require(it.all { el -> el.strictString()?.length in 1..128 })
            }
            subs["autoDownloadChannels"]?.takeUnless { it is JsonNull }?.let {
                require(it is kotlinx.serialization.json.JsonArray && it.size <= 1000)
                require(it.all { el -> el.strictString()?.length in 1..128 })
            }
            subs["hiddenSections"]?.takeUnless { it is JsonNull }?.let {
                require(it is JsonObject && it.size <= 1000)
                require(it.all { (key, value) ->
                    key.length in 1..128 && value is kotlinx.serialization.json.JsonArray &&
                        value.all { el -> el.strictString() in setOf("videos", "shorts", "playlists") }
                })
            }
            subs["hiddenChannelNames"]?.takeUnless { it is JsonNull }?.let {
                require(it is JsonObject && it.size <= 1000)
                require(it.all { (key, value) -> key.length in 1..128 && value.strictString()?.length in 1..128 })
            }
            subs["channelGroups"]?.takeUnless { it is JsonNull }?.let {
                require(it is kotlinx.serialization.json.JsonArray && it.size <= 20)
                require(it.all { el -> el.strictString()?.length in 1..40 })
            }
            subs["channelGroupOf"]?.takeUnless { it is JsonNull }?.let {
                require(it is JsonObject && it.size <= 1000)
                require(it.all { (key, value) -> key.length in 1..128 && value.strictString()?.length in 0..40 })
            }
            // Mod.20: watched ids, pinned channels, snoozed channels
            // (channel id -> snooze expiry, epoch millis). Same
            // shape-checking as the rest; absent in older backups.
            subs["watchedVideoIds"]?.takeUnless { it is JsonNull }?.let {
                require(it is kotlinx.serialization.json.JsonArray && it.size <= 10000)
                require(it.all { el -> el.strictString()?.length in 1..128 })
            }
            subs["pinnedChannels"]?.takeUnless { it is JsonNull }?.let {
                require(it is kotlinx.serialization.json.JsonArray && it.size <= 1000)
                require(it.all { el -> el.strictString()?.length in 1..128 })
            }
            subs["snoozedChannels"]?.takeUnless { it is JsonNull }?.let {
                require(it is JsonObject && it.size <= 1000)
                require(it.all { (key, value) -> key.length in 1..128 && value.strictLong()?.let { millis -> millis > 0L } == true })
            }
            // mod.64: channel directory entries "id\u001fname".
            subs["channelDirectory"]?.takeUnless { it is JsonNull }?.let {
                require(it is kotlinx.serialization.json.JsonArray && it.size <= 2000)
                require(it.all { el -> el.strictString()?.length in 3..300 })
            }
        }
        json.decodeFromJsonElement(SettingsBackupData.serializer(), root)
    }.onFailure { AppLog.event(AppLog.Category.EXTENSION, "settings_import_parse_failed", failure = it) }
        .getOrNull()

    private fun JsonElement.strictString(): String? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

    private fun JsonElement.strictBoolean(): Boolean? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content
            ?.takeIf { it == "true" || it == "false" }?.toBoolean()

    /** A JSON number (never a string) as a Long, or null. Epoch-millis
     *  values (snooze expiries) are validated through this. */
    private fun JsonElement.strictLong(): Long? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content?.toLongOrNull()

    private fun JsonElement.integerIn(range: IntRange): Boolean =
        (this as? JsonPrimitive)?.let { it !is JsonNull && !it.isString && it.content.toIntOrNull() in range } == true

    /**
     * Applies a parsed backup. [context] is optional, like in
     * [export]: when it is given, the watched-videos list and the
     * snoozed channels the backup carries are restored through
     * [restoreWatchedIds] / [restoreSnoozedChannels]; when it is null
     * those two fields are skipped (the rest still applies).
     */
    /** mod.64 (suggestion 37): the restorable parts of a backup, so the
     *  preview can offer restoring only some of them. */
    enum class Part { SETTINGS, SUBSCRIPTIONS, DOWNLOADS }

    fun apply(data: SettingsBackupData, manager: ExtensionManager, downloadPrefs: DownloadPrefs, context: Context? = null,
              parts: Set<Part> = Part.entries.toSet()) {
        val operation = AppLog.operation(AppLog.Category.EXTENSION, "settings_import")
        try {
            require(data.schema == SCHEMA && data.version == VERSION) { "invalid_settings_schema" }
            require(data.hapticStrength == null || data.hapticStrength in 0..100) { "invalid_haptic_strength" }
            data.download?.maxConnections?.let {
                require(it in com.hhst.youtubelite.downloader.core.DownloadSettings.MIN_CONNECTIONS..
                    com.hhst.youtubelite.downloader.core.DownloadSettings.MAX_CONNECTIONS) { "invalid_connection_count" }
            }
            if (Part.SETTINGS in parts && (data.preferences != null || data.hapticStrength != null))
                manager.importPreferences(data.preferences.orEmpty(), data.hapticStrength)
            if (Part.SUBSCRIPTIONS in parts) data.subscriptions?.let { subs ->
                manager.importSubsState(
                    channelOrder = subs.channelOrder,
                    autoDownloadChannels = subs.autoDownloadChannels?.toSet(),
                    hiddenSections = subs.hiddenSections,
                    hiddenChannelNames = subs.hiddenChannelNames,
                    channelGroups = subs.channelGroups,
                    groupOf = subs.channelGroupOf,
                    pinnedChannels = subs.pinnedChannels?.toSet(),
                )
                // Watched / snoozed live in Context-owned stores the
                // manager cannot reach, so they restore here (only
                // when a Context was supplied, and only when the
                // backup actually carries them).
                if (context != null) {
                    subs.watchedVideoIds?.let { restoreWatchedIds(context, it.toSet()) }
                    subs.snoozedChannels?.let { restoreSnoozedChannels(context, it) }
                }
                // mod.64: merge the channel directory (add/update only,
                // a restore never drops a channel name we already know).
                subs.channelDirectory?.let { entries ->
                    val incoming = entries.mapNotNull { entry ->
                        val sep = entry.indexOf('\u001f')
                        if (sep <= 0) null else entry.substring(0, sep).trim() to entry.substring(sep + 1).trim()
                    }.filter { (id, name) -> id.isNotEmpty() && name.isNotEmpty() }
                    if (incoming.isNotEmpty()) {
                        val merged = (incoming + manager.subsChannelDirectory())
                            .distinctBy { it.first }
                        manager.setSubsChannelDirectory(merged)
                    }
                }
            }
            if (Part.DOWNLOADS in parts) data.download?.let { download ->
                download.wifiOnly?.let { downloadPrefs.setWifiOnly(it) }
                download.maxConnections?.let { downloadPrefs.setMaxConnections(it) }
                download.defaultQuality?.let { downloadPrefs.setDefaultQuality(it) }
            }
            operation.finish(DiagnosticOutcome.SUCCESS, fields = mapOf(
                "known_preferences" to data.preferences?.keys?.count { it in PreferenceKeys.DEFAULTS },
                "subscriptions_restored" to (data.subscriptions != null)))
        } catch (failure: Throwable) {
            operation.finish(DiagnosticOutcome.FAILURE, "apply_failed", failure)
            throw failure
        }
    }
}
