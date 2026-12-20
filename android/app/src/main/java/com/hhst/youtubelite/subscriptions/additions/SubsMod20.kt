package com.hhst.youtubelite.subscriptions.additions

import android.content.Context
import com.hhst.youtubelite.home.domain.FeedItem

/**
 * Mod.20 additions: hidden videos (item 3) and the video blocker
 * (item 9). All additive; nothing here changes downloads, playback or
 * background behaviour.
 */

// --- Hide a video (item 3) ---
/** A video hidden from the feed, with the display fields the Hidden
 *  videos list needs (the feed no longer shows it, so the list cannot
 *  re-read them from the loaded items). */
data class HiddenVideo(
    val id: String,
    val title: String,
    val author: String,
    val artwork: String,
)

/**
 * Hidden videos (mod.20 item 3): video ids hidden from the
 * Subscriptions feed with the long-press sheet's "Hide video" row.
 * Hiding does NOT mark the video watched — the WatchedStore is never
 * touched here, so unhiding brings the video back exactly as it was.
 * A plain SharedPreferences file, capped at 500 ids, oldest first out
 * (same pattern as AutoDownloadStore).
 */
class HiddenVideosStore(context: Context) {
    private val prefs = context.getSharedPreferences("subs_hidden_videos", Context.MODE_PRIVATE)

    fun hiddenVideos(): List<HiddenVideo> =
        prefs.getString(KEY, "").orEmpty().split("\n").mapNotNull { line ->
            val parts = line.split(SEPARATOR)
            if (parts.isEmpty() || parts[0].isBlank()) null
            else HiddenVideo(parts[0], parts.getOrNull(1).orEmpty(), parts.getOrNull(2).orEmpty(), parts.getOrNull(3).orEmpty())
        }

    fun hiddenIds(): Set<String> = hiddenVideos().map { it.id }.toSet()

    fun isHidden(videoId: String): Boolean = videoId in hiddenIds()

    fun hide(video: HiddenVideo) {
        if (video.id.isBlank()) return
        val next = (hiddenVideos().filter { it.id != video.id } + video).takeLast(MAX_KEPT)
        prefs.edit().putString(KEY, next.joinToString("\n") { listOf(it.id, it.title, it.author, it.artwork).joinToString(SEPARATOR) }).apply()
    }

    fun restore(videoId: String) {
        val next = hiddenVideos().filter { it.id != videoId }
        prefs.edit().putString(KEY, next.joinToString("\n") { listOf(it.id, it.title, it.author, it.artwork).joinToString(SEPARATOR) }).apply()
    }

    companion object {
        private const val KEY = "hidden_videos"
        private const val SEPARATOR = "\u001F"
        private const val MAX_KEPT = 500
    }
}

// --- Video blocker (item 9) ---
/**
 * Blocked channels + auto-block rules (mod.20 item 9), kept in one
 * SharedPreferences file ("subs_blocker") so no ExtensionManager
 * change was needed:
 * - blocked channels: "id<sep>name" lines (the name is what the
 *   management list shows; the feed only needs the id);
 * - keywords: one per line, matched case-insensitively against the
 *   video title or the channel name;
 * - min views: videos with fewer views than this are auto-blocked
 *   (0 = off);
 * - language: "" = off, "ar" = block Arabic-script titles, "other" =
 *   block non-Arabic-script titles (a script heuristic — the feed
 *   carries no language field, so this is the closest the data gets).
 * While the blocker toggle is off the ViewModel reads all of these as
 * empty / 0 / "", so nothing is blocked.
 */
class SubsBlockerStore(context: Context) {
    private val prefs = context.getSharedPreferences("subs_blocker", Context.MODE_PRIVATE)

    fun blockedChannels(): Map<String, String> =
        prefs.getString(KEY_BLOCKED, "").orEmpty().split("\n").mapNotNull { line ->
            val parts = line.split(SEPARATOR)
            if (parts.isEmpty() || parts[0].isBlank()) null else parts[0] to parts.getOrNull(1).orEmpty()
        }.toMap()

    fun blockedChannelIds(): Set<String> = blockedChannels().keys

    fun isBlocked(channelId: String): Boolean = channelId in blockedChannelIds()

    fun blockChannel(channelId: String, name: String) {
        if (channelId.isBlank()) return
        val next = blockedChannels() + (channelId to name)
        saveBlocked(next)
    }

    fun unblockChannel(channelId: String) {
        saveBlocked(blockedChannels() - channelId)
    }

    private fun saveBlocked(blocked: Map<String, String>) {
        prefs.edit().putString(KEY_BLOCKED,
            blocked.entries.joinToString("\n") { "${it.key}$SEPARATOR${it.value}" }).apply()
    }

    fun keywords(): List<String> =
        prefs.getString(KEY_KEYWORDS, "").orEmpty().split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    fun addKeyword(keyword: String) {
        val clean = keyword.trim()
        if (clean.isEmpty()) return
        val next = (keywords() + clean).distinct()
        prefs.edit().putString(KEY_KEYWORDS, next.joinToString("\n")).apply()
    }

    fun removeKeyword(keyword: String) {
        prefs.edit().putString(KEY_KEYWORDS, keywords().filter { it != keyword }.joinToString("\n")).apply()
    }

    /** Minimum views for a video to stay visible; 0 = no view rule. */
    fun minViews(): Int = prefs.getInt(KEY_MIN_VIEWS, 0)

    fun setMinViews(views: Int) {
        prefs.edit().putInt(KEY_MIN_VIEWS, views.coerceAtLeast(0)).apply()
    }

    /** "" = off, "ar" = Arabic-script titles, "other" = non-Arabic-script titles. */
    fun language(): String = prefs.getString(KEY_LANGUAGE, "").orEmpty()

    fun setLanguage(value: String) {
        prefs.edit().putString(KEY_LANGUAGE, value).apply()
    }

    companion object {
        private const val KEY_BLOCKED = "blocked_channels"
        private const val KEY_KEYWORDS = "blocked_keywords"
        private const val KEY_MIN_VIEWS = "blocked_min_views"
        private const val KEY_LANGUAGE = "blocked_language"
        private const val SEPARATOR = "\u001F"
    }
}

private val VIEWS_REGEX = Regex("([\\d,.]+)\\s*([KM]?)\\s*views", RegexOption.IGNORE_CASE)

/**
 * Views from the feed metadata ("1.2M views · 3 days ago" -> 1200000,
 * "12K views" -> 12000, "1,234 views" -> 1234). Null when the metadata
 * carries no view count — an unparsable count never blocks a video.
 */
fun parseViewsFromMetadata(metadata: String): Long? {
    val match = VIEWS_REGEX.find(metadata) ?: return null
    val number = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
    val multiplier = when (match.groupValues[2].uppercase()) {
        "K" -> 1_000.0
        "M" -> 1_000_000.0
        else -> 1.0
    }
    return (number * multiplier).toLong()
}

/** True when most of the title's letters are Arabic-script. */
fun titleIsArabicScript(title: String): Boolean {
    val letters = title.filter { it.isLetter() }
    if (letters.isEmpty()) return false
    // Arabic (0600–06FF), Arabic Supplement (0750–077F), Arabic
    // Extended-A (08A0–08FF), Presentation Forms-A (FB50–FDFF)
    // and -B (FE70–FEFF).
    val arabic = letters.count {
        it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' || it in '\u08A0'..'\u08FF' ||
            it in '\uFB50'..'\uFDFF' || it in '\uFE70'..'\uFEFF'
    }
    return arabic * 2 > letters.length
}

/**
 * Auto-block check (mod.20 item 9): a video is auto-blocked when its
 * title or channel name contains a blocked keyword, its view count is
 * below the stored minimum (when set), or its title is in a blocked
 * language (script heuristic — see [SubsBlockerStore]). Returns false
 * immediately when nothing is configured, so the feed filter costs
 * nothing for a user who never set a rule.
 */
fun isAutoBlocked(video: FeedItem.Video, keywords: List<String>, minViews: Int, language: String): Boolean {
    if (keywords.isEmpty() && minViews <= 0 && language.isBlank()) return false
    if (keywords.isNotEmpty()) {
        val haystack = "${video.title} ${video.author}".lowercase()
        if (keywords.any { it.isNotBlank() && haystack.contains(it.lowercase()) }) return true
    }
    if (minViews > 0) {
        val views = parseViewsFromMetadata(video.metadata)
        if (views != null && views < minViews) return true
    }
    when (language) {
        "ar" -> if (titleIsArabicScript(video.title)) return true
        // A title with no letters at all (emoji / numbers only) is not
        // "non-Arabic" — it is unknown, so it stays visible.
        "other" -> if (video.title.any { it.isLetter() } && !titleIsArabicScript(video.title)) return true
    }
    return false
}
