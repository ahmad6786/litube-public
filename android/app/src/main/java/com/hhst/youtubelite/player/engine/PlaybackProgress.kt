package com.hhst.youtubelite.player.engine

internal object PlaybackProgress {
    const val SAFE_ZONE_MS = 5_000L

    enum class Write { SKIP, SAVE, CLEAR }

    /**
     * Near start: clear, so seeking back to the beginning replaces the old
     * forward point instead of leaving it to resume from (mod.68: the saved
     * position is always the last actual position, forward or backward).
     * Mid-roll: save. Near/at end or [playbackEnded]: clear so a finished
     * video cannot resume mid-roll. Unknown duration: skip, nothing proven.
     */
    fun write(positionMs: Long, durationMs: Long, playbackEnded: Boolean): Write {
        if (playbackEnded) return Write.CLEAR
        if (durationMs <= 0) return Write.SKIP
        if (positionMs >= durationMs - SAFE_ZONE_MS) return Write.CLEAR
        if (positionMs > SAFE_ZONE_MS) return Write.SAVE
        return Write.CLEAR
    }

    fun clampStartMs(startMs: Long, durationMs: Long): Long {
        if (startMs <= 0L) return 0L
        if (durationMs <= 0L) return startMs
        return startMs.coerceAtMost((durationMs - 1L).coerceAtLeast(0L))
    }

    /**
     * Explicit share `t=` (including 0) beats everything; applied once per
     * load. Otherwise the position saved on THIS device wins over the
     * account's (mod.68): the local point is the last actual position the
     * user left here, including a seek backward, while the account point
     * only ever moves forward with watch reporting — letting it win made a
     * seek back + exit reopen at the old forward point. The account point
     * is the fallback when this device has none (first open here).
     */
    fun resolveStartMs(explicitStartMs: Long?, rememberedMs: Long, durationMs: Long, remoteMs: Long? = null): Long {
        val remote = remoteMs?.takeIf { it >= 0 }?.let {
            if (durationMs > 0 && it >= durationMs - SAFE_ZONE_MS) 0L else it
        }
        val raw = explicitStartMs ?: rememberedMs.takeIf { it > 0L } ?: remote ?: rememberedMs
        return clampStartMs(raw, durationMs)
    }

    fun cacheKey(videoId: String, owner: String): String {
        val identity = java.security.MessageDigest.getInstance("SHA-256")
            .digest(owner.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
        return "player:progress:$identity:$videoId"
    }
}
