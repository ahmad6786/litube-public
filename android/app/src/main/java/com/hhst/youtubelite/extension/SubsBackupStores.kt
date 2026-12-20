package com.hhst.youtubelite.extension

import android.content.Context
import com.hhst.youtubelite.subscriptions.additions.SnoozeStore
import com.hhst.youtubelite.subscriptions.additions.WatchedStore

/**
 * Watched / snoozed state for the settings backup (mod.20 item 6).
 *
 * These two live in their own SharedPreferences files, owned by a
 * Context — neither [SettingsBackup] nor [ExtensionManager] has one,
 * so the backup entry points take an optional Context and reach the
 * stores through these helpers. The helpers mirror the stores'
 * file/key layout exactly:
 * - WatchedStore (SubsAdditions.kt): file "subs_watched", key
 *   "watched_video_ids" (a string set).
 * - SnoozeStore (SubsMod18.kt): file "subs_snooze", key
 *   "snoozed_channel_ids" (comma-separated ids) plus one
 *   "snooze_until_<channelId>" long per channel.
 * If those classes ever change their keys, these constants must move
 * with them. Reading goes through the stores' own public API; only
 * the bulk writes go through the raw file, because neither store
 * offers a replace-the-whole-set method (and import semantics are
 * "the backup carries the whole set, so it replaces it").
 */

/** Watched video ids, as the backup carries them. */
fun exportWatchedIds(context: Context): Set<String> =
    WatchedStore(context).watchedIds()

/**
 * Still-active snoozes (channel id -> expiry, epoch millis). An
 * expired snooze is left out — it already ended, and re-importing it
 * would hide a channel that should be back.
 */
fun exportSnoozedChannels(context: Context, nowMillis: Long = System.currentTimeMillis()): Map<String, Long> {
    val store = SnoozeStore(context)
    return store.snoozedIds()
        .mapNotNull { id -> store.snoozeUntil(id).takeIf { it > nowMillis }?.let { id to it } }
        .toMap()
}

/**
 * Replace the watched-videos set with the backup's set. Only what
 * the backup carries is written — ids absent from the backup stay
 * absent (the backup is the whole set, not a delta).
 */
fun restoreWatchedIds(context: Context, ids: Set<String>) {
    val clean = ids.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    context.getSharedPreferences(WATCHED_PREFS, Context.MODE_PRIVATE)
        .edit().putStringSet(WATCHED_KEY, clean).apply()
}

/**
 * Replace the snoozed channels with the backup's map. Entries whose
 * expiry already passed are dropped, so a snooze that ended while
 * the backup sat around never hides a channel again. Stale
 * per-channel expiry keys left by a previous restore are removed.
 */
fun restoreSnoozedChannels(context: Context, snoozed: Map<String, Long>, nowMillis: Long = System.currentTimeMillis()) {
    val active = snoozed.filter { (id, until) -> id.isNotBlank() && until > nowMillis }
    val prefs = context.getSharedPreferences(SNOOZE_PREFS, Context.MODE_PRIVATE)
    val oldIds = prefs.getString(SNOOZE_IDS_KEY, "").orEmpty()
        .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    val edit = prefs.edit().putString(SNOOZE_IDS_KEY, active.keys.joinToString(","))
    for ((id, until) in active) edit.putLong(SNOOZE_UNTIL_PREFIX + id, until)
    for (id in oldIds - active.keys) edit.remove(SNOOZE_UNTIL_PREFIX + id)
    edit.apply()
}

private const val WATCHED_PREFS = "subs_watched"
private const val WATCHED_KEY = "watched_video_ids"
private const val SNOOZE_PREFS = "subs_snooze"
private const val SNOOZE_IDS_KEY = "snoozed_channel_ids"
private const val SNOOZE_UNTIL_PREFIX = "snooze_until_"
