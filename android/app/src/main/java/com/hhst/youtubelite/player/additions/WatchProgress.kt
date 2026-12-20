package com.hhst.youtubelite.player.additions

import android.content.Context
import java.util.Locale

/**
 * How much of each video has been watched, kept where the lists can read it:
 * the Downloads card shows the same bar and `12:34 / 42:10` the player uses.
 * The engine writes here as it plays, so an interrupted session is still right.
 */
object WatchProgress {

    private const val PREFS = "litube_watch_progress"
    private const val MAX_ENTRIES = 500

    data class Progress(val positionMs: Long, val durationMs: Long) {
        val fraction: Float
            get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

        val finished: Boolean
            get() = durationMs > 0L && fraction >= 0.98f

        /** `12:34 / 42:10` — position then length, as the player writes it. */
        fun timeLabel(): String = "${clock(positionMs)} / ${clock(durationMs)}"

        fun positionLabel(): String = clock(positionMs)

        fun percent(): Int = (fraction * 100f).toInt()
    }

    fun save(context: Context, videoId: String, positionMs: Long, durationMs: Long) {
        if (videoId.isBlank() || durationMs <= 0L) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val value = "$positionMs|$durationMs|${System.currentTimeMillis()}"
        prefs.edit().putString(key(videoId), value).apply()
        if (prefs.all.size > MAX_ENTRIES) {
            val oldest = prefs.all.entries
                .sortedBy { (it.value as? String)?.substringAfterLast('|')?.toLongOrNull() ?: 0L }
                .take(prefs.all.size - MAX_ENTRIES)
                .map { it.key }
            prefs.edit().apply { oldest.forEach { remove(it) } }.apply()
        }
    }

    fun get(context: Context, videoId: String): Progress? {
        if (videoId.isBlank()) return null
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key(videoId), null)
            ?: return null
        val parts = raw.split('|')
        if (parts.size < 2) return null
        val position = parts[0].toLongOrNull() ?: return null
        val duration = parts[1].toLongOrNull() ?: return null
        if (duration <= 0L) return null
        return Progress(position.coerceAtLeast(0L), duration)
    }

    fun clear(context: Context, videoId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(key(videoId)).apply()
    }

    private fun key(videoId: String) = "p_$videoId"

    private fun clock(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val total = ms / 1000L
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }
}
