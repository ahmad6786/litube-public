package com.hhst.youtubelite.player.additions

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * mod.63, second approved batch (suggestions 16, 17, 21, 22, 43):
 * a clean frame snapshot, subtitle timing offset, frame-by-frame
 * stepping while paused, ambient glow around the player, and player
 * buttons that can be hidden and reordered.
 *
 * This file is the pure logic behind all five, kept Android-free so the
 * unit tests stay JVM-cheap. The Android halves (PixelCopy capture,
 * saving the picture, the glow overlay) live in FrameCapture.kt; the
 * settings rows live in PlayerExtrasSettingsRows.kt. Every feature has
 * its own toggle in Settings ← Player (see PreferenceKeys); defaults
 * keep the previous behaviour (ambient off, original button layout,
 * subtitle offset zero).
 */

/** Suggestion 43: the top-bar player buttons Ahmad can hide/reorder. */
enum class PlayerButtonId(val stored: String) {
    SUBTITLES("subtitles"),
    SNAPSHOT("snapshot"),
    MORE("more"),
    ;

    companion object {
        fun fromStored(value: String): PlayerButtonId? =
            entries.firstOrNull { it.stored == value }
    }
}

/** One button in the layout: where it sits, and whether it shows. */
data class PlayerButtonSlot(val id: PlayerButtonId, val visible: Boolean)

object PlayerButtonLayout {
    /**
     * The layout that shipped before mod.63: subtitles then More in the
     * top bar. The snapshot button starts hidden (it lives in the More
     * sheet) so the chrome looks exactly as before until Ahmad puts it
     * in the bar himself.
     */
    val DEFAULT: List<PlayerButtonSlot> = listOf(
        PlayerButtonSlot(PlayerButtonId.SUBTITLES, visible = true),
        PlayerButtonSlot(PlayerButtonId.SNAPSHOT, visible = false),
        PlayerButtonSlot(PlayerButtonId.MORE, visible = true),
    )

    /**
     * Stored as a comma list in bar order; a hidden button is prefixed
     * with '-'. Parsing is tolerant: unknown names are dropped, a
     * button missing from the stored list (added by a newer version)
     * is appended visible at the end, and an empty/garbage value
     * falls back to [DEFAULT] so the bar can never end up broken.
     */
    fun parse(stored: String?): List<PlayerButtonSlot> {
        if (stored.isNullOrBlank()) return DEFAULT
        val seen = mutableSetOf<PlayerButtonId>()
        val slots = mutableListOf<PlayerButtonSlot>()
        for (part in stored.split(',')) {
            val name = part.trim()
            val hidden = name.startsWith("-")
            val id = PlayerButtonId.fromStored(name.removePrefix("-")) ?: continue
            if (!seen.add(id)) continue
            slots += PlayerButtonSlot(id, visible = !hidden)
        }
        if (slots.isEmpty()) return DEFAULT
        for (id in PlayerButtonId.entries) {
            if (id !in seen) slots += PlayerButtonSlot(id, visible = true)
        }
        return slots
    }

    fun encode(slots: List<PlayerButtonSlot>): String =
        slots.joinToString(",") { (if (it.visible) "" else "-") + it.id.stored }

    /** Move the slot at [index] one step ([delta] -1/+1); edges stay put. */
    fun move(slots: List<PlayerButtonSlot>, index: Int, delta: Int): List<PlayerButtonSlot> {
        val target = index + delta
        if (index !in slots.indices || target !in slots.indices) return slots
        val next = slots.toMutableList()
        val slot = next.removeAt(index)
        next.add(target, slot)
        return next
    }

    fun setVisible(
        slots: List<PlayerButtonSlot>,
        id: PlayerButtonId,
        visible: Boolean,
    ): List<PlayerButtonSlot> = slots.map {
        if (it.id == id) it.copy(visible = visible) else it
    }

    /** The buttons actually drawn in the bar, in order. */
    fun visibleIds(slots: List<PlayerButtonSlot>): List<PlayerButtonId> =
        slots.filter { it.visible }.map { it.id }
}

/**
 * Suggestion 17: subtitle timing offset. Positive delays the subtitles
 * (they appear later), negative advances them. Small 250 ms steps,
 * clamped to ±5 s, remembered per video, resettable to zero.
 */
object SubtitleOffset {
    const val STEP_MS = 250L
    const val MAX_MS = 5_000L

    fun clamp(offsetMs: Long): Long = offsetMs.coerceIn(-MAX_MS, MAX_MS)

    fun stepped(currentMs: Long, deltaMs: Long): Long = clamp(currentMs + deltaMs)

    /** "+1.25s" / "-0.50s" / "0s" — the number Ahmad sees in the sheet. */
    fun label(offsetMs: Long): String {
        if (offsetMs == 0L) return "0s"
        val sign = if (offsetMs > 0) "+" else "-"
        return sign + String.format(Locale.US, "%.2fs", abs(offsetMs) / 1000.0)
    }
}

/** One subtitle cue group and the position it belongs to. */
data class CueEntry(val startMs: Long, val texts: List<String>)

/**
 * The cue-history half of suggestion 17. ExoPlayer only hands over a
 * cue group when it becomes active, so the engine remembers every
 * group it has seen for this video and the display picks the group
 * that belongs to `position - offset`:
 *  - delaying (positive offset) is exact from the first pass, because
 *    the needed group is always in the past;
 *  - advancing (negative offset) is exact for any part already seen
 *    (after seeking back or replaying); on a first pass the next cue
 *    cannot be shown before the player delivers it, so it appears at
 *    its original moment while the previous cue still clears early.
 * Offset zero never goes through here — cues display exactly as
 * before mod.63.
 */
object CueHistory {
    /** Hard cap so a very long video cannot grow the list without bound. */
    const val MAX_ENTRIES = 4_000

    /**
     * Record [entry], replacing an existing group at the same start
     * (a rebuild or seek can deliver it twice). Keeps the list sorted
     * by start and trims the oldest groups past [MAX_ENTRIES].
     */
    fun record(history: List<CueEntry>, entry: CueEntry): List<CueEntry> {
        val without = history.filter { it.startMs != entry.startMs }
        val next = (without + entry).sortedBy { it.startMs }
        return if (next.size > MAX_ENTRIES) next.takeLast(MAX_ENTRIES) else next
    }

    /** The cue texts to show at [positionMs] with [offsetMs] applied. */
    fun displayed(history: List<CueEntry>, positionMs: Long, offsetMs: Long): List<String> {
        val target = positionMs - offsetMs
        var current: CueEntry? = null
        for (entry in history) {
            if (entry.startMs <= target) current = entry else break
        }
        return current?.texts ?: emptyList()
    }
}

/** Suggestion 21: one frame forward/back while paused. */
object FrameStep {
    /** Used when the stream does not report a frame rate (~30 fps). */
    const val DEFAULT_STEP_MS = 34L

    fun stepMs(frameRate: Float): Long =
        if (frameRate > 0f) (1000f / frameRate).roundToInt().toLong().coerceIn(10L, 100L)
        else DEFAULT_STEP_MS

    /** Where one step lands; never before zero or past the end. */
    fun target(positionMs: Long, direction: Int, frameRate: Float, durationMs: Long): Long {
        val next = positionMs + direction * stepMs(frameRate)
        return if (durationMs > 0) next.coerceIn(0L, durationMs) else next.coerceAtLeast(0L)
    }

    /** "1:23.456" — the paused frame's time, to the millisecond. */
    fun formatTimeMs(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSec = safe / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        val milli = safe % 1000
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d.%03d", h, m, s, milli)
        } else {
            String.format(Locale.US, "%d:%02d.%03d", m, s, milli)
        }
    }
}

/** Suggestion 22: ambient glow colour from the current frame. */
object AmbientGlow {
    /** Strength choices stored as a Long: 0 soft, 1 medium, 2 strong. */
    fun alphaForStrength(strength: Int): Float = when (strength.coerceIn(0, 2)) {
        0 -> 0.16f
        2 -> 0.48f
        else -> 0.30f
    }

    /**
     * Average colour of [pixels] (ARGB ints), ignoring fully
     * transparent ones. Returns 0 when there is nothing to average,
     * which the overlay treats as "no glow yet".
     */
    fun averageColor(pixels: IntArray): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0L
        for (pixel in pixels) {
            if ((pixel ushr 24) == 0) continue
            r += (pixel shr 16) and 0xFF
            g += (pixel shr 8) and 0xFF
            b += pixel and 0xFF
            count++
        }
        if (count == 0L) return 0
        return (0xFF shl 24) or
            ((r / count).toInt() shl 16) or
            ((g / count).toInt() shl 8) or
            (b / count).toInt()
    }

    /** Ease [from] toward [to] so the glow drifts instead of jumping. */
    fun blend(from: Int, to: Int, fraction: Float): Int {
        if (from == 0) return to
        if (to == 0) return from
        val f = fraction.coerceIn(0f, 1f)
        fun channel(shift: Int): Int {
            val a = (from shr shift) and 0xFF
            val b = (to shr shift) and 0xFF
            return (a + (b - a) * f).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}

/** Suggestion 16: where a snapshot is saved. Stored as a Long. */
object SnapshotSave {
    const val GALLERY = 0
    const val APP_FILES = 1

    fun fromStored(value: Long): Int = if (value == 1L) APP_FILES else GALLERY

    /** "LiTube_20261220_173045.jpg" style name, safe on every filesystem. */
    fun fileName(timestampMs: Long): String {
        val format = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        return "LiTube_" + format.format(java.util.Date(timestampMs)) + ".jpg"
    }
}
