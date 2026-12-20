package com.hhst.youtubelite.subscriptions.additions

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.hhst.youtubelite.R
import com.hhst.youtubelite.home.domain.FeedItem
import com.hhst.youtubelite.subscriptions.SubscriptionsActivity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * Mod.18 additions. All additive; nothing here changes downloads,
 * playback or background behaviour.
 */

// --- Duration filter (item 4) ---
/** Video-length buckets: short < 4 min, medium 4–20 min, long > 20 min. */
enum class SubsDurationFilter {
    SHORT, MEDIUM, LONG;

    companion object {
        const val SHORT_MAX_SECONDS = 240
        const val MEDIUM_MAX_SECONDS = 1200
    }
}

/**
 * The duration bucket of a video, or null when it has no bucket: live
 * videos (no fixed length) and videos whose duration cannot be parsed.
 * Null means "no duration to filter on" — callers show such videos
 * regardless of the active filter (live streams bypass the filter
 * instead of being forced into "long").
 */
fun durationFilterOf(video: FeedItem.Video): SubsDurationFilter? {
    if (video.live) return null
    val seconds = parseDurationSeconds(video.duration) ?: return null
    return when {
        seconds < SubsDurationFilter.SHORT_MAX_SECONDS -> SubsDurationFilter.SHORT
        seconds <= SubsDurationFilter.MEDIUM_MAX_SECONDS -> SubsDurationFilter.MEDIUM
        else -> SubsDurationFilter.LONG
    }
}

/**
 * Publication date of a video, or null when it cannot be established.
 * Prefers the ISO date in `age`; falls back to the "N days/weeks/
 * months/years ago" text in `metadata` via [publishedDaysAgo] (a video
 * with unknown age has no date — date-range marking never marks it).
 */
fun publishedDate(video: FeedItem.Video, nowMillis: Long = System.currentTimeMillis()): LocalDate? {
    val age = video.age?.trim().orEmpty()
    if (age.isNotBlank()) {
        try {
            return LocalDate.parse(age.substringBefore('T'))
        } catch (_: DateTimeParseException) { /* fall through to metadata */ }
    }
    val daysAgo = publishedDaysAgo(video, nowMillis) ?: return null
    return Instant.ofEpochMilli(nowMillis).atZone(ZoneOffset.UTC).toLocalDate().minusDays(daysAgo.toLong())
}

// --- Channel snooze (item 2) ---
/**
 * Hides a channel until a stored expiry (7 or 30 days from the snooze
 * tap), then it returns by itself. One expiry key per channel plus an
 * id set, mirroring the hidden-channel bookkeeping in ExtensionManager.
 * Expired entries are cleared on load ([clearExpired]) — a snooze never
 * needs a manual un-snooze to end, though the Channels overlay offers one.
 */
class SnoozeStore(context: Context) {
    private val prefs = context.getSharedPreferences("subs_snooze", Context.MODE_PRIVATE)

    fun snoozedIds(): Set<String> =
        prefs.getString(KEY_IDS, "").orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun snoozeUntil(channelId: String): Long = prefs.getLong(KEY_PREFIX + channelId, 0L)

    fun isSnoozed(channelId: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val until = snoozeUntil(channelId)
        return until > 0L && until > nowMillis
    }

    fun snooze(channelId: String, days: Int, nowMillis: Long = System.currentTimeMillis()) {
        if (channelId.isBlank() || days <= 0) return
        val until = nowMillis + days * 86_400_000L
        val ids = snoozedIds() + channelId
        prefs.edit()
            .putString(KEY_IDS, ids.joinToString(","))
            .putLong(KEY_PREFIX + channelId, until)
            .apply()
    }

    fun unsnooze(channelId: String) {
        val ids = snoozedIds() - channelId
        prefs.edit()
            .putString(KEY_IDS, ids.joinToString(","))
            .remove(KEY_PREFIX + channelId)
            .apply()
    }

    /** Drops every expired snooze; returns the ids still snoozed. */
    fun clearExpired(nowMillis: Long = System.currentTimeMillis()): Set<String> {
        val expired = snoozedIds().filter { snoozeUntil(it) <= nowMillis }
        if (expired.isEmpty()) return snoozedIds()
        val remaining = snoozedIds() - expired.toSet()
        val edit = prefs.edit().putString(KEY_IDS, remaining.joinToString(","))
        for (id in expired) edit.remove(KEY_PREFIX + id)
        edit.apply()
        return remaining
    }

    companion object {
        private const val KEY_IDS = "snoozed_channel_ids"
        private const val KEY_PREFIX = "snooze_until_"
    }
}

/** Formats a snooze expiry (epoch millis) as dd/MM/yyyy in local time. */
fun formatSnoozeUntil(untilMillis: Long): String =
    Instant.ofEpochMilli(untilMillis).atZone(ZoneId.systemDefault()).toLocalDate()
        .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))

// --- New-video notifications (item 6) ---
/**
 * New-video notifications, fired only from the existing feed-refresh
 * path (the mod.16 auto-download check already runs there and sees new
 * videos) — no new background job, nothing runs while the app is
 * closed. A video counts as new when its id was never seen on a feed
 * refresh while its channel was opted in; seen ids are capped at 500.
 * One notification per channel per refresh (channel name as the title),
 * tapping it opens Subscriptions. Live uploads count as new videos
 * (a stream starting is worth hearing about); watched videos do not
 * (already seen by definition, but filtered anyway).
 */
class SubsNewVideoNotifier(private val context: Context) {
    private val prefs = context.getSharedPreferences("subs_new_video_seen", Context.MODE_PRIVATE)

    private fun seenIds(): Set<String> =
        prefs.getString(KEY_SEEN, "").orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun markSeen(ids: List<String>) {
        if (ids.isEmpty()) return
        val next = (seenIds() + ids.filter { it.isNotBlank() }).distinct().takeLast(MAX_KEPT)
        prefs.edit().putString(KEY_SEEN, next.joinToString(",")).apply()
    }

    /**
     * Checks the just-loaded feed for new uploads from opted-in
     * channels and notifies once per channel that has any. Ids of the
     * opted-in channels' current items are recorded as seen either
     * way, so a video is only ever "new" on the first refresh that
     * shows it — even when notifications are disabled in the system.
     */
    fun checkAndNotify(
        items: List<FeedItem.Video>,
        notifyChannels: Set<String>,
        watchedIds: Set<String>,
    ) {
        if (notifyChannels.isEmpty()) return
        val seen = seenIds()
        val fresh = items.filter { it.channelId in notifyChannels && it.id !in seen && it.id !in watchedIds }
        // Record everything shown from opted-in channels as seen now,
        // so the next refresh only flags videos that arrived after it.
        markSeen(items.filter { it.channelId in notifyChannels }.map { it.id })
        if (fresh.isEmpty()) return
        ensureNewVideosChannel(context)
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val byChannel = fresh.groupBy { it.channelId }
        for ((channelId, videos) in byChannel) {
            val name = videos.firstOrNull()?.author.orEmpty().ifBlank { channelId }
            val intent = SubscriptionsActivity.intent(context, signedIn = true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pending = PendingIntent.getActivity(
                context, channelId.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, NEW_VIDEOS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_play)
                .setContentTitle(name)
                .setContentText(context.getString(R.string.subs_new_videos_text, videos.size))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_BASE + (channelId.hashCode() and 0x7fffffff) % 100000, notification)
            } catch (_: SecurityException) {
                // Notification access can change after the enabled check.
            }
        }
    }

    companion object {
        const val NEW_VIDEOS_CHANNEL_ID = "subs_new_videos"
        private const val KEY_SEEN = "seen_video_ids"
        private const val MAX_KEPT = 500
        private const val NOTIFICATION_ID_BASE = 500000

        /** Channel for new-video notifications (mod.18), mirroring the
         *  download channel pattern in AndroidDownloadNotifications. */
        fun ensureNewVideosChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(NEW_VIDEOS_CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        NEW_VIDEOS_CHANNEL_ID,
                        context.getString(R.string.subs_new_videos_channel),
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply { description = context.getString(R.string.subs_new_videos_channel_desc) },
                )
            }
        }
    }
}
