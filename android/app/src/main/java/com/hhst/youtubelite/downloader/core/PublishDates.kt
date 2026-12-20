package com.hhst.youtubelite.downloader.core

import android.content.Context

/**
 * The date the video went up on YouTube — not the date it was downloaded.
 * Downloads sort by this, so a video downloaded today but published in 2019
 * sits where it belongs. The value is looked up once per video and kept.
 */
object PublishDates {

    private const val PREFS = "litube_publish_dates"
    private const val DATE_PREFIX = "d_"
    private const val MISSING_PREFIX = "m_"
    private const val MISSING_TTL_MS = 7L * 24 * 60 * 60 * 1000

    fun get(context: Context, videoId: String): Long? =
        prefs(context).getLong("d_$videoId", 0L).takeIf { it > 0L }

    fun put(context: Context, videoId: String, epochMs: Long) {
        if (videoId.isBlank() || epochMs <= 0L) return
        prefs(context).edit()
            .putLong(DATE_PREFIX + videoId, epochMs)
            .remove(MISSING_PREFIX + videoId)
            .apply()
    }

    /** A video whose date YouTube never returns: deleted, private, or
     *  members-only. Without this note the backfill asked again on every
     *  open, for a date that is not there (mod.37). */
    fun isMissing(context: Context, videoId: String): Boolean {
        val at = prefs(context).getLong(MISSING_PREFIX + videoId, 0L)
        return at > 0L && System.currentTimeMillis() - at in 0L..MISSING_TTL_MS
    }

    fun markMissing(context: Context, videoId: String) {
        if (videoId.isBlank()) return
        prefs(context).edit().putLong(MISSING_PREFIX + videoId, System.currentTimeMillis()).apply()
    }

    fun all(context: Context): Map<String, Long> =
        prefs(context).all.entries.mapNotNull { entry ->
            // Only real dates: the "no date here" notes are stored in the same
            // file and are not dates.
            if (!entry.key.startsWith(DATE_PREFIX)) return@mapNotNull null
            val id = entry.key.removePrefix(DATE_PREFIX)
            val value = entry.value as? Long ?: return@mapNotNull null
            if (value > 0L) id to value else null
        }.toMap()

    fun known(context: Context, videoId: String): Boolean = get(context, videoId) != null

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
