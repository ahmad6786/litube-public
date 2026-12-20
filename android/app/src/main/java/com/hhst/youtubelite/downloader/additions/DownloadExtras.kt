package com.hhst.youtubelite.downloader.additions

import android.content.Context
import java.util.Calendar
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * mod.62, first approved batch (suggestions 6, 9, 10, 33, 34, 35):
 * download sorting, a trash bin, scheduled downloads, local playlists
 * of downloads, rename + note, and sharing the downloaded file.
 *
 * Everything new lives in one small preferences file keyed by task id,
 * next to the download records — never inside them. No database schema
 * change, no file is renamed or moved, and deleting this file's data
 * would only lose the extras, never a download. Each feature has its
 * own toggle in download settings (see PreferenceKeys); defaults keep
 * the previous behaviour (publish-date order, instant delete).
 */

/** How the downloads list is ordered (suggestion 6). */
enum class DownloadSort {
    /** The order that shipped before mod.62: real YouTube publish date, newest first. */
    PUBLISH_DATE,
    NEWEST_DOWNLOAD,
    OLDEST_DOWNLOAD,
    LARGEST,
    SMALLEST,
    NAME,
    ;

    companion object {
        fun fromStored(value: Long): DownloadSort =
            entries.getOrElse(value.toInt()) { PUBLISH_DATE }
    }
}

/**
 * Order [list] by [sort]. Publish-date order keeps unknown dates at the
 * end, exactly as the grouping did before mod.62, so the default sort
 * changes nothing. Ties fall back to publish date, then name, so the
 * order is stable between opens.
 */
fun <T> sortDownloads(
    list: List<T>,
    sort: DownloadSort,
    publishMs: (T) -> Long,
    createdAtMs: (T) -> Long,
    bytes: (T) -> Long,
    name: (T) -> String,
): List<T> {
    val byPublish = compareByDescending<T> { publishMs(it) > 0L }
        .thenByDescending { publishMs(it) }
    val comparator = when (sort) {
        DownloadSort.PUBLISH_DATE -> byPublish
        DownloadSort.NEWEST_DOWNLOAD -> compareByDescending<T> { createdAtMs(it) }.then(byPublish)
        DownloadSort.OLDEST_DOWNLOAD -> compareBy<T> { createdAtMs(it) }.then(byPublish)
        DownloadSort.LARGEST -> compareByDescending<T> { bytes(it) }.then(byPublish)
        DownloadSort.SMALLEST -> compareBy<T> { bytes(it) }.then(byPublish)
        DownloadSort.NAME -> compareBy<T> { name(it).lowercase() }.then(byPublish)
    }
    return list.sortedWith(comparator)
}

/** Per-download extras, keyed by task id in the store below. */
@Serializable
data class DownloadMeta(
    /** Suggestion 34: display name only; the file and original title never change. */
    val displayName: String? = null,
    /** Suggestion 34: a note shown under the download, searchable. */
    val note: String? = null,
    /** Suggestion 9: when it went to the trash; 0 = not trashed. */
    val trashedAtMs: Long = 0L,
    /** Suggestion 10: when the scheduled start should fire; 0 = not scheduled. */
    val scheduledAtMs: Long = 0L,
    /** Suggestion 10: network condition chosen for the scheduled start. */
    val scheduleWifiOnly: Boolean = true,
    /** mod.67: duration read once from the downloaded file itself, cached
     *  here so the row never re-reads the file and never asks the network. */
    val durationMs: Long = 0L,
) {
    val isEmpty: Boolean
        get() = displayName.isNullOrBlank() && note.isNullOrBlank() &&
            trashedAtMs <= 0L && scheduledAtMs <= 0L && durationMs <= 0L
}

/** Suggestion 33: a local playlist of downloads, on this phone only. */
@Serializable
data class LocalPlaylist(
    val id: String,
    val name: String,
    /** Task ids, in play order. Deleting the playlist never deletes downloads. */
    val taskIds: List<String> = emptyList(),
    val createdAtMs: Long = 0L,
)

object DownloadExtrasLogic {
    const val DAY_MS = 24L * 60 * 60 * 1000

    /** Trash entries past their keep-days are purged for good. */
    fun trashExpired(meta: DownloadMeta, nowMs: Long, keepDays: Long): Boolean =
        meta.trashedAtMs > 0L && keepDays > 0L && nowMs - meta.trashedAtMs >= keepDays * DAY_MS

    /** Whole days left in the trash, for the row label; never negative. */
    fun trashDaysLeft(meta: DownloadMeta, nowMs: Long, keepDays: Long): Long {
        if (meta.trashedAtMs <= 0L) return keepDays
        val elapsedDays = (nowMs - meta.trashedAtMs).coerceAtLeast(0L) / DAY_MS
        return (keepDays - elapsedDays).coerceAtLeast(0L)
    }

    /**
     * Next occurrence of [hour]:[minute] local time strictly after
     * [nowMs] — today if it is still ahead, tomorrow otherwise.
     */
    fun nextTriggerMs(hour: Int, minute: Int, nowMs: Long): Long {
        val next = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMs) add(Calendar.DAY_OF_YEAR, 1)
        }
        return next.timeInMillis
    }

    /** Add a download to a playlist once; adding it again changes nothing. */
    fun playlistAdd(playlist: LocalPlaylist, taskId: String): LocalPlaylist =
        if (taskId.isBlank() || taskId in playlist.taskIds) playlist
        else playlist.copy(taskIds = playlist.taskIds + taskId)

    fun playlistRemove(playlist: LocalPlaylist, taskId: String): LocalPlaylist =
        playlist.copy(taskIds = playlist.taskIds - taskId)

    /** Move one entry up/down by one place; at the edge it stays put. */
    fun playlistMove(playlist: LocalPlaylist, taskId: String, delta: Int): LocalPlaylist {
        val from = playlist.taskIds.indexOf(taskId)
        if (from < 0) return playlist
        val to = (from + delta).coerceIn(0, playlist.taskIds.lastIndex)
        if (to == from) return playlist
        val ids = playlist.taskIds.toMutableList()
        ids.removeAt(from)
        ids.add(to, taskId)
        return playlist.copy(taskIds = ids)
    }

    /** Shuffled play order; the stored order is never touched. */
    fun <T> shuffledOrder(items: List<T>, random: Random = Random.Default): List<T> =
        if (items.size < 2) items else items.shuffled(random)

    /**
     * Suggestion 35: a real mime type for the shared file, from its
     * extension, so receiving apps offer themselves correctly instead
     * of every app matching the old wildcard.
     */
    fun shareMime(uriText: String?, audioOnly: Boolean): String {
        val ext = uriText.orEmpty().substringBefore('?').substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> if (audioOnly) "audio/webm" else "video/webm"
            "mov" -> "video/quicktime"
            "ts" -> "video/mp2t"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "opus", "ogg" -> "audio/ogg"
            "srt" -> "application/x-subrip"
            "vtt" -> "text/vtt"
            else -> if (audioOnly) "audio/*" else "video/*"
        }
    }

    /** Search matches the original title, the display name and the note. */
    fun matchesSearch(query: String, title: String, author: String?, meta: DownloadMeta?): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return title.lowercase().contains(q) ||
            author.orEmpty().lowercase().contains(q) ||
            meta?.displayName.orEmpty().lowercase().contains(q) ||
            meta?.note.orEmpty().lowercase().contains(q)
    }
}

/**
 * The extras store: one preferences file, JSON values, read-modify-write
 * under a lock so concurrent writers (UI + scheduled worker) cannot lose
 * each other's entries.
 */
object DownloadExtrasStore {
    private const val PREFS = "downloads_extras"
    private const val KEY_META = "meta_by_task"
    private const val KEY_PLAYLISTS = "local_playlists"
    private const val KEY_SORT = "download_sort"
    private const val KEY_TRASH_DAYS = "trash_keep_days"

    const val DEFAULT_TRASH_DAYS = 30L

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }
    private val metaSerializer = MapSerializer(String.serializer(), DownloadMeta.serializer())
    private val playlistsSerializer = ListSerializer(LocalPlaylist.serializer())

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun meta(context: Context): Map<String, DownloadMeta> = synchronized(lock) {
        val raw = prefs(context).getString(KEY_META, null) ?: return emptyMap()
        runCatching { json.decodeFromString(metaSerializer, raw) }.getOrDefault(emptyMap())
    }

    fun metaFor(context: Context, taskId: String): DownloadMeta? = meta(context)[taskId]

    /** Update one download's extras; an empty result removes the entry. */
    fun updateMeta(context: Context, taskId: String, change: (DownloadMeta) -> DownloadMeta) {
        if (taskId.isBlank()) return
        synchronized(lock) {
            val all = metaLocked(context).toMutableMap()
            val updated = change(all[taskId] ?: DownloadMeta())
            if (updated.isEmpty) all.remove(taskId) else all[taskId] = updated
            prefs(context).edit()
                .putString(KEY_META, json.encodeToString(metaSerializer, all))
                .apply()
        }
    }

    private fun metaLocked(context: Context): Map<String, DownloadMeta> {
        val raw = prefs(context).getString(KEY_META, null) ?: return emptyMap()
        return runCatching { json.decodeFromString(metaSerializer, raw) }.getOrDefault(emptyMap())
    }

    fun playlists(context: Context): List<LocalPlaylist> = synchronized(lock) {
        val raw = prefs(context).getString(KEY_PLAYLISTS, null) ?: return emptyList()
        runCatching { json.decodeFromString(playlistsSerializer, raw) }.getOrDefault(emptyList())
    }

    fun savePlaylists(context: Context, playlists: List<LocalPlaylist>) {
        synchronized(lock) {
            prefs(context).edit()
                .putString(KEY_PLAYLISTS, json.encodeToString(playlistsSerializer, playlists))
                .apply()
        }
    }

    fun sort(context: Context): DownloadSort =
        DownloadSort.fromStored(prefs(context).getLong(KEY_SORT, 0L))

    fun setSort(context: Context, sort: DownloadSort) {
        prefs(context).edit().putLong(KEY_SORT, sort.ordinal.toLong()).apply()
    }

    fun trashDays(context: Context): Long =
        prefs(context).getLong(KEY_TRASH_DAYS, DEFAULT_TRASH_DAYS).coerceIn(1L, 365L)

    fun setTrashDays(context: Context, days: Long) {
        prefs(context).edit().putLong(KEY_TRASH_DAYS, days.coerceIn(1L, 365L)).apply()
    }

    // JSON round-trip helpers, also used by the unit tests.
    internal fun encodeMeta(map: Map<String, DownloadMeta>): String =
        json.encodeToString(metaSerializer, map)

    internal fun decodeMeta(raw: String): Map<String, DownloadMeta> =
        runCatching { json.decodeFromString(metaSerializer, raw) }.getOrDefault(emptyMap())

    internal fun encodePlaylists(list: List<LocalPlaylist>): String =
        json.encodeToString(playlistsSerializer, list)

    internal fun decodePlaylists(raw: String): List<LocalPlaylist> =
        runCatching { json.decodeFromString(playlistsSerializer, raw) }.getOrDefault(emptyList())
}
