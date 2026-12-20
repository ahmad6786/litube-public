package com.hhst.youtubelite.core

/**
 * mod.38: why a thumbnail could not be saved, as a value of its own.
 *
 * The Downloads screen showed one blanket line ("cannot save the image, check
 * the network") for every cause, so a video YouTube has no artwork for, a host
 * that refused the request and a full disk all read the same. The fetch layer
 * already knows which one happened; this maps its reason onto the thing he can
 * act on, and the screen picks the matching text.
 */
enum class ThumbnailFailure {
    /** The row has no thumbnail URL at all. */
    NO_URL,

    /** YouTube has no image for this video at any size (404/204 everywhere). */
    NO_IMAGE,

    /** No connection, DNS failure, timeout, refused host, or a 5xx. */
    OFFLINE,

    /** YouTube answered 403 for every attempt. */
    REFUSED,

    /** YouTube answered 429 (rate limited). */
    RATE_LIMITED,

    /** The bytes arrived but the file could not be written (full disk). */
    STORAGE,

    /** The bytes arrived and were not a usable image. */
    CORRUPT,

    /** Anything else, including a cancelled attempt. */
    UNKNOWN,
    ;

    companion object {
        /** Maps a fetch reason ("http_404", "transport_failed", "store_failed"…) to a cause. */
        fun of(reason: String?): ThumbnailFailure = when {
            reason.isNullOrBlank() -> UNKNOWN
            reason == "no_url" -> NO_URL
            reason == "no_image" -> NO_IMAGE
            reason == "store_failed" || reason == "ENOSPC" -> STORAGE
            reason == "decode_failed" || reason == "body_limit" -> CORRUPT
            reason == "host_rejected" || reason == "transport_failed" || reason == "cancelled" -> OFFLINE
            reason.startsWith("http_404") || reason.startsWith("http_204") -> NO_IMAGE
            reason.startsWith("http_403") -> REFUSED
            reason.startsWith("http_429") -> RATE_LIMITED
            reason.startsWith("http_5") -> OFFLINE
            reason.startsWith("http_") -> UNKNOWN
            else -> UNKNOWN
        }
    }
}
