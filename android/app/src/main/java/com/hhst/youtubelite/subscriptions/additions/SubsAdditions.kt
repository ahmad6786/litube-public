package com.hhst.youtubelite.subscriptions.additions

import android.content.Context
import com.hhst.youtubelite.R
import com.hhst.youtubelite.home.domain.FeedItem
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * Additive helpers for the Subscriptions additions. Nothing here changes
 * LiTube's download, playback or background behaviour.
 *
 * Shorts rule (user-specified): a video is a Short when the server says so
 * OR its duration is under 3 minutes (180 seconds). Live videos are never Shorts.
 */
// Mod (mod.14): labelRes localises the section name for the filter
// chips, the feed section headers and the hidden-channels list, so it
// follows the chosen app language. (mod.15: the English label field
// is gone — every use now goes through labelRes.)
enum class SubsSection(val key: String, val labelRes: Int) {
    VIDEOS("videos", R.string.subs_section_videos),
    SHORTS("shorts", R.string.subs_section_shorts),
    PLAYLISTS("playlists", R.string.subs_section_playlists),
}

/** "2:34" -> 154, "1:02:03" -> 3723, "LIVE" / blank / garbage -> null. */
fun parseDurationSeconds(duration: String): Int? {
    val clean = duration.trim()
    if (clean.isBlank() || clean.equals("LIVE", ignoreCase = true)) return null
    val parts = clean.split(":")
    if (parts.size !in 2..3 || parts.any { it.isBlank() || it.any { c -> !c.isDigit() } }) return null
    return try {
        if (parts.size == 2) parts[0].toInt() * 60 + parts[1].toInt()
        else parts[0].toInt() * 3600 + parts[1].toInt() * 60 + parts[2].toInt()
    } catch (_: NumberFormatException) { null }
}

fun isShortVideo(video: FeedItem.Video): Boolean {
    if (video.live) return false
    if (video.short) return true
    val seconds = parseDurationSeconds(video.duration) ?: return false
    return seconds in 1 until 180
}

fun sectionOf(video: FeedItem.Video): SubsSection =
    if (isShortVideo(video)) SubsSection.SHORTS else SubsSection.VIDEOS

/**
 * Days since publication. `age` is usually an ISO date (yyyy-MM-dd, from the
 * published timestamp); `metadata` may carry "3 days ago" / "5 hours ago".
 * Returns null when the age cannot be established — callers keep such items
 * rather than dropping something they cannot prove is expired.
 */
fun publishedDaysAgo(video: FeedItem.Video, nowMillis: Long = System.currentTimeMillis()): Int? {
    val age = video.age?.trim().orEmpty()
    if (age.isNotBlank()) {
        try {
            val date = LocalDate.parse(age.substringBefore('T'))
            val days = (nowMillis / 86_400_000L) - date.atStartOfDay(ZoneOffset.UTC).toEpochSecond() / 86_400L
            if (days >= 0) return days.toInt()
        } catch (_: DateTimeParseException) { /* fall through to metadata */ }
    }
    val text = video.metadata.lowercase()
    val daysAgo = Regex("(\\d+)\\s+days?\\s+ago").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (daysAgo != null) return daysAgo
    val weeksAgo = Regex("(\\d+)\\s+weeks?\\s+ago").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (weeksAgo != null) return weeksAgo * 7
    val monthsAgo = Regex("(\\d+)\\s+months?\\s+ago").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (monthsAgo != null) return monthsAgo * 30
    // "1 year ago" / "2 years ago" / "a year ago" — without this, a year-old
    // item has no provable age and withinWindow() keeps it even under 30d.
    val yearsAgo = Regex("(\\d+)\\s+years?\\s+ago").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (yearsAgo != null) return yearsAgo * 365
    if (Regex("\\b(a|an)\\s+year\\s+ago\\b").containsMatchIn(text)) return 365
    if (Regex("\\d+\\s+(hours?|minutes?|seconds?)\\s+ago").containsMatchIn(text)) return 0
    if (Regex("\\b(today|just now|streamed\\s+\\d+)\\b").containsMatchIn(text)) return 0
    return null
}

fun withinWindow(video: FeedItem.Video, days: Int, nowMillis: Long = System.currentTimeMillis()): Boolean {
    if (days <= 0) return true
    val ago = publishedDaysAgo(video, nowMillis) ?: return true
    return ago < days
}

/**
 * Channels whose Videos, Shorts AND Playlists sections are all hidden
 * (mod.7): they vanish from the Subscriptions feed entirely — no avatar
 * in the top strip, no channel header or section rows below — as if the
 * channel did not exist. Partially hidden channels (only some sections
 * hidden) are untouched. `hiddenSections` holds "channelId/section"
 * entries, so a channel counts as fully hidden once all three sections
 * are recorded for it. Shared by the screen (strip + feed) and the
 * ViewModel (the reorder seed must skip fully hidden channels, since
 * they have no strip row).
 */
fun fullyHiddenChannelIds(hiddenSections: Set<String>): Set<String> {
    val counts = mutableMapOf<String, Int>()
    for (entry in hiddenSections) {
        val id = entry.substringBefore("/", "")
        if (id.isNotEmpty()) counts[id] = (counts[id] ?: 0) + 1
    }
    return counts.filterValues { it >= 3 }.keys
}

/**
 * Record of videos auto-download already tried (mod.16). A plain
 * SharedPreferences file, separate from the download database — so a
 * video Ahmad deleted is not queued again on the next refresh, and a
 * video whose download failed is not re-enqueued forever (the download
 * engine retries its own failures). Capped at 500 ids, oldest first out.
 */
class AutoDownloadStore(context: Context) {
    private val prefs = context.getSharedPreferences("subs_auto_download", Context.MODE_PRIVATE)

    fun attemptedIds(): List<String> =
        prefs.getString(KEY, "").orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }

    fun hasAttempted(videoId: String): Boolean = videoId in attemptedIds().toSet()

    fun markAttempted(videoIds: List<String>) {
        if (videoIds.isEmpty()) return
        val next = (attemptedIds() + videoIds.filter { it.isNotBlank() }).distinct().takeLast(MAX_KEPT)
        prefs.edit().putString(KEY, next.joinToString(",")).apply()
    }

    companion object {
        private const val KEY = "attempted_video_ids"
        private const val MAX_KEPT = 500
    }
}

/**
 * Persistent "downloaded = watched" state. This store is a plain
 * SharedPreferences file, separate from the download database and from the
 * downloaded files themselves — so the state survives deleting the file,
 * clearing a download record, or re-installing the download.
 * Long-press in Subscriptions toggles it without downloading anything.
 */
class WatchedStore(context: Context) {
    private val prefs = context.getSharedPreferences("subs_watched", Context.MODE_PRIVATE)

    fun watchedIds(): Set<String> = prefs.getStringSet(KEY, emptySet())?.toSet().orEmpty()

    fun isWatched(videoId: String): Boolean = watchedIds().contains(videoId)

    fun setWatched(videoId: String, watched: Boolean) {
        val next = watchedIds().toMutableSet()
        if (watched) next.add(videoId) else next.remove(videoId)
        prefs.edit().putStringSet(KEY, next).apply()
    }

    /** Mark many ids watched in one write (bulk actions, completed downloads). */
    fun markAllWatched(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val next = watchedIds().toMutableSet()
        if (!next.addAll(ids)) return
        prefs.edit().putStringSet(KEY, next).apply()
    }

    /** Returns the new state. */
    fun toggle(videoId: String): Boolean {
        val next = !isWatched(videoId)
        setWatched(videoId, next)
        return next
    }

    companion object { private const val KEY = "watched_video_ids" }
}
